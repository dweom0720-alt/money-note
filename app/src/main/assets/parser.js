// 머니노트 — 금융 알림 문자 인식 규칙
// 입력: { text, sender, ts(알림 받은 시각 ms) }
// 출력: 카드 / 입출금 / 배당·분배금 항목 1개 또는 null
(function (root) {
  'use strict';

  var AMT = /([\d,]+)\s*원/;
  var DT = /(\d{1,2})\/(\d{1,2})\s+(\d{1,2}):(\d{2})/;

  function num(s) { return parseInt(String(s).replace(/[^\d]/g, ''), 10) || 0; }
  function pad(n) { return (n < 10 ? '0' : '') + n; }

  // 문자에 연도가 없으므로 알림 받은 시각으로 연도를 정함 (1월에 받은 12월 문자는 작년)
  function mkDate(m, d, hh, mm, ts) {
    var ref = new Date(ts || Date.now());
    var y = ref.getFullYear();
    if (m > ref.getMonth() + 1 + 1) y -= 1;
    return y + '-' + pad(m) + '-' + pad(d) + (hh != null ? ' ' + pad(hh) + ':' + pad(mm) : '');
  }
  function ymd(s) {
    var m = String(s).match(/(\d{4})\s*[.\-\/년]\s*(\d{1,2})\s*[.\-\/월]\s*(\d{1,2})/);
    return m ? m[1] + '-' + pad(+m[2]) + '-' + pad(+m[3]) : null;
  }
  function lines(t) {
    return String(t).replace(/\r/g, '').split('\n').map(function (s) { return s.trim(); })
      .filter(function (s) { return s; });
  }
  function isMeta(l) { return /^(누적|잔여|잔액|한도|이용가능|사용가능)/.test(l.replace(/\s/g, '')); }

  // ───────── 카드 ─────────
  function parseCard(text, ts) {
    var L = lines(text), head = -1, issuer, card, cancel = false, m;
    for (var i = 0; i < L.length; i++) {
      var s = L[i];
      if (/회원님|안내입니다/.test(s)) continue;
      // 삼성0033승인 / 삼성법인4903 / 삼성0033취소 / 삼성0033해외승인
      m = s.match(/^삼성\s*(법인|체크|가족)?\s*(\d{4})\s*(해외)?\s*(승인|취소|결제)?/);
      if (m) {
        if (m[1] === '법인') return { kind: 'skip', why: '법인카드' };   // 법인카드는 모으지 않음
        issuer = '삼성카드'; card = '삼성' + (m[1] || '') + ' ' + m[2]; cancel = /취소/.test(s); head = i; break;
      }
      // 현대 모빌리티 승인 / 현대 지마켓스마일승인 / 현대카드M 승인
      m = s.match(/^현대(?:카드)?\s*(.*?)\s*(해외)?\s*(승인|취소)/);
      if (m) {
        if (/법인/.test(m[1] || '')) return { kind: 'skip', why: '법인카드' };
        issuer = '현대카드'; card = '현대 ' + (m[1] || '카드').trim(); cancel = m[3] === '취소'; head = i; break;
      }
    }
    if (head < 0) return null;
    var amount = null, inst = '', date = null, merchant = '';
    for (var j = head + 1; j < L.length; j++) {
      var l = L[j];
      if (isMeta(l)) continue;
      var d = l.match(DT);
      if (d) {
        date = mkDate(+d[1], +d[2], +d[3], +d[4], ts);
        var rest = l.slice(d.index + d[0].length).trim();
        if (rest && !AMT.test(rest)) merchant = merchant || rest;
        if (amount == null && AMT.test(l.slice(0, d.index))) amount = num(l.slice(0, d.index).match(AMT)[1]);
        continue;
      }
      var a = l.match(AMT);
      if (a && amount == null) {
        amount = num(a[1]);
        var im = l.match(/(일시불|\d+\s*개월|할부)/); inst = im ? im[1].replace(/\s/g, '') : '';
        continue;
      }
      if (!merchant && !/원$/.test(l)) merchant = l;
    }
    if (amount == null || !date) return null;
    if (/취소/.test(text) && !cancel && /취소/.test(L[head] || '')) cancel = true;
    return { kind: 'card', issuer: issuer, card: card, amount: cancel ? -amount : amount,
      cancel: cancel, inst: inst, merchant: merchant || '(가맹점 없음)', date: date };
  }

  // ───────── 입출금 ─────────
  function parseToss(text, ts) {
    if (!/토스뱅크/.test(text)) return null;
    var L = lines(text);
    var head = L[0] || '';
    var dir = null;
    if (/입금/.test(head) || /입금(됐|되었)/.test(text)) dir = 'in';
    else if (/출금|이체|납부|송금/.test(head) || /(출금|이체|송금)(됐|되었)/.test(text)) dir = 'out';
    if (!dir) return null;
    var a = text.match(AMT); if (!a) return null;
    var d = text.match(DT); if (!d) return null;
    var after = L.slice(L.findIndex(function (l) { return DT.test(l); }) + 1)
      .filter(function (l) { return !isMeta(l); });
    var memo = after.join(' ');
    var kindName = (head.match(/\[(.+?)\]/) || [])[1] || '';
    kindName = kindName.replace(/\s*안내$/, '');
    if (!memo) {
      var bm = L.find(function (l) { return !/^\[/.test(l) && !/님,/.test(l) && !/통장$/.test(l) && !DT.test(l); });
      memo = bm || kindName;
    }
    return { kind: 'bank', bank: '토스뱅크', account: '토스뱅크', dir: dir, amount: num(a[1]),
      memo: memo, type: kindName || (dir === 'in' ? '입금' : '출금'),
      date: mkDate(+d[1], +d[2], +d[3], +d[4], ts) };
  }

  function parseNH(text, ts) {
    var t = String(text).replace(/\s+/g, ' ').trim();
    // '농협 …', '[Web발신] 농협…', 'NH농협 …', '[NH농협은행] …', '농협은행 …' 모두 인정
    var h = t.replace(/^(\[(Web발신|국외발신|국제발신)\]\s*)+/, '');
    if (!/^\[?\s*(NH)?\s*농협(은행)?/.test(h) && !(/농협/.test(t) && /\d{3}-\d{2,4}-[\d*]+/.test(t))) return null;
    var KW = '(입금|출금|이체|지급|인출|송금|대체)';
    var m = t.match(new RegExp('((?:[가-힣A-Za-z]*)' + KW + ')\\s*([\\d,]+)\\s*원'));
    var amt, kw, kwFull, after;
    if (m) { kwFull = m[1]; kw = m[2]; amt = m[3]; after = t.slice(m.index + m[0].length); }
    else {
      var m2 = t.match(new RegExp('([\\d,]+)\\s*원\\s*((?:[가-힣A-Za-z]*)' + KW + ')'));
      if (!m2) return null;
      amt = m2[1]; kwFull = m2[2]; kw = m2[3]; after = t.slice(m2.index + m2[0].length); m = m2;
    }
    var dir = kw === '입금' ? 'in' : 'out';
    var d = t.match(DT) || t.match(/(\d{1,2})[.\-](\d{1,2})\s+(\d{1,2}):(\d{2})/); if (!d) return null;
    var acc = (t.match(/\d{3}-\d{2,4}-[\d*]+/) || [''])[0];
    var accTail = acc ? acc.replace(/[^\d]/g, '').slice(-2) : '';
    var memo = '';
    var p = after.match(/^\s*\(([^)]+)\)/);
    if (p) memo = p[1];
    else if (acc) {
      memo = t.slice(t.indexOf(acc) + acc.length).replace(/잔액.*$/, '').replace(m[0], '').trim();
    }
    return { kind: 'bank', bank: '농협', account: '농협' + (accTail ? ' **' + accTail : ''), dir: dir,
      amount: num(amt), memo: memo, type: kwFull,
      date: mkDate(+d[1], +d[2], +d[3], +d[4], ts) };
  }

  // ───────── 배당·분배금 ─────────
  var BRANDS = ['TIGER', 'KODEX', 'ACE', 'SOL', 'RISE', 'KBSTAR', 'PLUS', 'HANARO', 'KOSEF', 'ARIRANG',
    'TIMEFOLIO', 'TIME', 'KIWOOM', 'WON', 'BNK', 'UNICORN', '1Q', 'HK', 'ITF', 'FOCUS', 'TRUSTON', 'DAISHIN343', '마이다스', '에셋플러스'];
  function shortName(n) {
    n = String(n || '').trim();
    n = n.replace(/\(주식[^)]*\)|\(채권[^)]*\)|\(파생[^)]*\)|\(혼합[^)]*\)/g, '');
    n = n.replace(/(증권)?상장지수투자신탁.*$/, '').replace(/상장지수.*$/, '').trim();
    for (var i = 0; i < BRANDS.length; i++) {
      var k = n.indexOf(BRANDS[i]);
      if (k > 0) { n = n.slice(k); break; }
    }
    return n || '(종목 미확인)';
  }
  // 종목코드 → 종목명 (문자에 코드만 오는 경우). 이름이 바뀐 종목은 기존 이름으로 맞춰 한 종목으로 집계
  var CODES = {
    '472150': 'TIGER배당커버드콜액티브'
  };
  function codeOf(s) { var m = String(s || '').match(/(?:^|[^0-9A-Z])A?([0-9][0-9A-Z]{5})(?![0-9A-Z])/); return m ? m[1] : ''; }
  function field(t, labels) {
    for (var i = 0; i < labels.length; i++) {
      var re = new RegExp(labels[i] + '\\s*[:：]?\\s*([\\d,]+)\\s*원');
      var m = t.match(re); if (m) return num(m[1]);
    }
    return null;
  }
  function parseDividend(text, ts) {
    var t = String(text);
    // 종목명에 '배당'이 들어간 경우(예: TIGER배당커버드콜액티브)를 빼고 판단하기 위해 종목명 줄·ETF 이름을 지운 본문
    var body = t.replace(/(종목|상품|펀드)\s*명?\s*[:：][^\n]*/g, '')
      .replace(new RegExp('(' + BRANDS.join('|') + ')[^\\s,]*', 'g'), '')
      .replace(/[가-힣A-Za-z0-9]*상장지수[^\s]*/g, '');
    // 반드시 '배당금'·'분배금'이라는 말이 있어야 배당으로 봄
    if (!/배당금|분배금|배당\s*(입금|지급)|분배\s*(입금|지급)/.test(body) || !AMT.test(t)) {
      if (/체결|매수|매도|주문/.test(t) && /증권|나무|mPOP/.test(t)) return { kind: 'skip', why: '매매체결' };
      return null;
    }
    // 매수·매도 체결 안내는 배당 아님
    if (/체결|매수|매도|주문/.test(body)) return { kind: 'skip', why: '매매체결' };
    // 지급 '예정'·'예상' 안내는 실제 입금이 아니므로 제외 (입금 안내만 집계)
    if (/예정|예상|공시/.test(t) && !/입금\s*안내|입금(되었|됐|완료)|지급\s*완료/.test(t)) return null;
    var broker = /NH투자|나무/.test(t) ? 'NH투자증권' : /삼성증권|mPOP|엠팝/.test(t) ? '삼성증권' :
      ((t.match(/\[([^\]]*증권)\]/) || [])[1] || '증권사');
    var type = /분배/.test(t) ? '분배금' : '배당금';
    var nm = t.match(/(?:종목|상품|펀드)\s*명?\s*[:：]\s*([^\n]+)/) || t.match(/(?:종목|상품)\s*명\s*([^\n:：]+)/) || t.match(/종목\s*[:：]?\s*([^\n]+)/);
    // 종목코드: '종목코드 : 472150', '종목명 : 472150', 'TIGER…(472150)' 모두 처리
    var code = (t.match(/(?:종목|상품)?\s*코드\s*[:：]?\s*A?([0-9][0-9A-Z]{5})/) || [])[1] || (nm ? codeOf(nm[1]) : '');
    var nmText = nm ? nm[1].replace(/코드\s*[:：]?\s*A?[0-9][0-9A-Z]{5}/, '').replace(/\(?\s*A?[0-9][0-9A-Z]{5}\s*\)?/, '').trim() : '';
    if (/^코드/.test(nmText) || !/[가-힣A-Za-z]{2}/.test(nmText)) nmText = '';
    var name = code && CODES[code] ? CODES[code] : nmText ? shortName(nmText) : code ? '종목코드 ' + code : '(종목 미확인)';
    var gross = field(t, ['세전금액', '세전', '배당금액', '분배금액', '지급금액']);
    var net = field(t, ['세후금액', '세후', '실지급액', '입금액', '입금금액']);
    var tax = field(t, ['세금합계', '세금', '원천징수']);
    if (net == null && gross != null && tax != null) net = gross - tax;
    if (net == null) { var a = t.match(AMT); net = num(a[1]); }
    if (gross == null) gross = net + (tax || 0);
    var pay = (t.match(/(입금|지급)\s*일\s*[:：]?\s*([^\n]+)/) || [])[2];
    var date = pay ? ymd(pay) : null;
    var dateGuessed = !date;
    if (!date) {
      var d = t.match(DT) || t.match(/(\d{1,2})\/(\d{1,2})/);
      date = d ? mkDate(+d[1], +d[2], null, null, ts) : mkDate(new Date(ts).getMonth() + 1, new Date(ts).getDate(), null, null, ts);
    }
    var base = (t.match(/기준\s*일\s*[:：]?\s*([^\n]+)/) || [])[1];
    // 누구 계좌로 들어왔는지: '2090***7 홍*동 님 계좌로' / '홍*동 고객님' / '계좌번호 : 7000****-01'
    var acct = '', owner = '', mo;
    if ((mo = t.match(/([\d*][\d*\-]{5,})\s+([가-힣A-Za-z*]{2,6})\s*(?:님|고객님|회원님)\s*(?:의\s*)?계좌/))) { acct = mo[1]; owner = mo[2]; }
    if (!acct && (mo = t.match(/계좌\s*(?:번호)?\s*[:：]?\s*([\d*][\d*\-]{5,})/))) acct = mo[1];
    if (!owner && (mo = t.match(/([가-힣A-Za-z]*\*[가-힣A-Za-z*]*|[가-힣]{2,4})\s*(?:님|고객님|회원님)(?![가-힣])/))) owner = mo[1];
    return { kind: 'div', broker: broker, type: type, name: name, code: code,
      fullName: nmText || (nm ? nm[1].trim() : ''), gross: gross, net: net, tax: tax == null ? gross - net : tax,
      baseDate: base ? ymd(base) : null, owner: owner, acct: acct, dateGuessed: dateGuessed, date: date.slice(0, 10), guessed: !nm && !code };
  }

  function parse(rec) {
    var text = String(rec.text || ''), ts = rec.ts || Date.now();
    var r = parseCard(text, ts) || parseNH(text, ts) || parseToss(text, ts) || parseDividend(text, ts);
    if (r) { r.rid = rec.id; r.src = rec.src; }
    return r;
  }

  // 한 번에 붙여넣은 여러 문자를 낱개로 나눔
  function split(blob) {
    var t = String(blob).replace(/\r/g, '');
    var parts = t.split(/\n\s*\n(?=\s*(?:\[|삼성\s*(?:법인|체크|가족)?\s*\d{4}|현대|농협|[^\n]*회원님|[^\n]*안내))/);
    var out = [];
    parts.forEach(function (p) {
      // 농협 문자는 한 줄짜리가 연달아 올 수 있음
      var sub = p.split(/\n(?=농협)/);
      sub.forEach(function (s) { if (s.trim()) out.push(s.trim()); });
    });
    // 빈 줄 기준으로 나눴는데 머리 없이 떨어진 조각은 앞 조각에 붙임
    var merged = [];
    out.forEach(function (s) {
      var probe = parse({ text: s, ts: Date.now() });
      if (!probe && merged.length && !/^\[|^삼성|^현대|^농협/.test(s)) merged[merged.length - 1] += '\n\n' + s;
      else merged.push(s);
    });
    return merged;
  }

  // 카카오톡 '대화 내보내기' 파일 → 메시지별 {text, ts, sender}
  function h24(ap, h) { h = +h; if (ap === '오후' && h < 12) h += 12; if (ap === '오전' && h === 12) h = 0; return h; }
  function kakaoExport(blob) {
    var L = String(blob).replace(/^\uFEFF/, '').replace(/\r/g, '').split('\n');
    var out = [], cur = null, day = null, m;
    var reDay = /^-+\s*(\d{4})년\s*(\d{1,2})월\s*(\d{1,2})일.*?-+\s*$/;
    var reA = /^\[(.+?)\]\s*\[(오전|오후)\s*(\d{1,2}):(\d{2})\]\s?(.*)$/;
    var reB = /^(\d{4})\s*[년.]\s*(\d{1,2})\s*[월.]\s*(\d{1,2})\s*[일.]?\s*(오전|오후)\s*(\d{1,2}):(\d{2}),\s*(.+?)\s:\s?(.*)$/;
    var reDayB = /^(\d{4})\s*[년.]\s*(\d{1,2})\s*[월.]\s*(\d{1,2})\s*[일.]?\s*(?:[월화수목금토일]요일)?\s*$/;
    function push() { if (cur && cur.text.trim()) { cur.text = cur.text.trim(); out.push(cur); } cur = null; }
    for (var i = 0; i < L.length; i++) {
      var l = L[i];
      if ((m = l.match(reDay))) { push(); day = [+m[1], +m[2], +m[3]]; continue; }
      if ((m = l.match(reA)) && day) {
        push();
        cur = { sender: m[1], ts: new Date(day[0], day[1] - 1, day[2], h24(m[2], m[3]), +m[4]).getTime(), text: m[5] };
        continue;
      }
      if ((m = l.match(reB))) {
        push();
        cur = { sender: m[7], ts: new Date(+m[1], +m[2] - 1, +m[3], h24(m[4], m[5]), +m[6]).getTime(), text: m[8] };
        continue;
      }
      if (reDayB.test(l.trim()) && !cur) continue;
      if (cur) cur.text += '\n' + l;
    }
    push();
    return out;
  }
  function isKakaoExport(t) { return /카카오톡 대화|저장한 날짜|^-{5,}\s*\d{4}년/m.test(String(t).slice(0, 2000)); }

  var api = { parse: parse, split: split, shortName: shortName, kakaoExport: kakaoExport, isKakaoExport: isKakaoExport };
  if (typeof module !== 'undefined' && module.exports) module.exports = api; else root.Parser = api;
})(this);
