// node test/parser.test.js — 실제 문자 형식(숫자·이름은 가짜)으로 인식 규칙 확인
const P = require('../app/src/main/assets/parser.js');
const assert = require('assert');
const TS = new Date('2026-12-09T15:30:00+09:00').getTime();
const S = {
 samsung: `삼성1234승인 홍*동\n222,000원 일시불\n12/09 15:24 아이큐안경\n누적4,019,457원`,
 samsungCorp: `삼성법인5678\n161,000원 일시불\n12/09 13:17 한정식궁원\n잔여한도25,743,200원`,
 tossAuto: `[요금납부 출금 안내]\n홍*동님, 내 토스뱅크 통장에서 50,000원이 자동이체 됐어요.\n12/07 19:30\n삼성화12049`,
 tossAtm: `[출금 안내]\n홍*동님, 200,000원이 출금됐어요.\n토스뱅크 통장\n11/25 11:45\nATM현금`,
 nhDiv: `[NH투자증권] 분배금 입금 안내\n1111111***1 홍*동 님 계좌로 분배금 입금 안내 드립니다. \n\n1. 종목명 : 미래에셋TIGER배당커버드콜액티브증권상장지수투자신탁(주식)  \n2. 기준일 : 2026.10.30\n3. 세전금액 : 1,509,300원\n  세후금액 :1,435,000원\n  세금합계 : 74,300원\n4. 입금일: 2026.11.03 \n\n자세한 내용은 관리 영업점(8:00~17:00) 및 고객지원센터(8:00 ~ 18:00)로 문의주시기 바랍니다. \n\n▶ 나의 거래내역 확인하기 \n나무: https://link.mynamuh.com/x`,
 hyundaiMob: `홍*동 회원님, 현대카드 승인 안내입니다.\n\n현대 모빌리티 승인 \n12/03 07:39 \n19,200원 일시불 \n코오롱글로벌FS춘향점순천방향             \n누적 472,474원`,
 hyundaiG: `현대 지마켓스마일승인 홍*동\n2,900원 일시불\n11/19 10:13 꼭멤버\n누적1,922,224원`,
 nhOut: `농협12/07 20:08 111-11-****11 자동출금50,000원(삼성화12054) 잔액10,525,175원`,
 nhIn: `농협 입금100,000원\n12/04 11:06 111-11-****11 삼성증권 잔액10,605,175원`,
};
const r = k => P.parse({ text: S[k], ts: TS });
let x;
x = r('samsung'); assert.deepStrictEqual([x.kind,x.card,x.amount,x.merchant,x.date,x.inst],['card','삼성 1234',222000,'아이큐안경','2026-12-09 15:24','일시불']);
x = r('samsungCorp'); assert.deepStrictEqual([x.kind,x.why],['skip','법인카드']);
x = r('hyundaiMob'); assert.deepStrictEqual([x.card,x.amount,x.merchant,x.date],['현대 모빌리티',19200,'코오롱글로벌FS춘향점순천방향','2026-12-03 07:39']);
x = r('hyundaiG'); assert.deepStrictEqual([x.card,x.amount,x.merchant],['현대 지마켓스마일',2900,'꼭멤버']);
x = r('tossAuto'); assert.deepStrictEqual([x.kind,x.bank,x.dir,x.amount,x.memo,x.type],['bank','토스뱅크','out',50000,'삼성화12049','요금납부 출금']);
x = r('tossAtm'); assert.deepStrictEqual([x.dir,x.amount,x.memo,x.date],['out',200000,'ATM현금','2026-11-25 11:45']);
x = r('nhOut'); assert.deepStrictEqual([x.bank,x.account,x.dir,x.amount,x.memo,x.type],['농협','농협 **11','out',50000,'삼성화12054','자동출금']);
x = r('nhIn'); assert.deepStrictEqual([x.dir,x.amount,x.memo,x.date],['in',100000,'삼성증권','2026-12-04 11:06']);
x = r('nhDiv'); assert.deepStrictEqual([x.kind,x.broker,x.type,x.name,x.gross,x.net,x.tax,x.date,x.baseDate,x.guessed],
 ['div','NH투자증권','분배금','TIGER배당커버드콜액티브',1509300,1435000,74300,'2026-11-03','2026-10-30',false]);
assert.deepStrictEqual([x.owner,x.acct],['홍*동','1111111***1']);
// 취소
x = P.parse({ text: '삼성1234취소 홍*동\n222,000원 일시불\n12/09 16:00 아이큐안경\n누적3,797,457원', ts: TS });
assert.strictEqual(x.amount, -222000); assert.strictEqual(x.cancel, true);
// 1월에 받은 12월 문자 → 작년
x = P.parse({ text: S.samsung, ts: new Date('2027-01-02T09:00:00+09:00').getTime() }); assert.strictEqual(x.date.slice(0,4), '2026');
// 토스 입금(추정 형식)
x = P.parse({ text: '[입금 안내]\n홍*동님, 300,000원이 입금됐어요.\n토스뱅크 통장\n12/05 09:10\n김철수', ts: TS });
assert.deepStrictEqual([x.dir,x.amount,x.memo],['in',300000,'김철수']);
// 일반 대화는 무시
assert.strictEqual(P.parse({ text: '오늘 점심 삼성역에서 만나요', ts: TS }), null);
// 붙여넣기 나누기
const blob = Object.values(S).join('\n\n');
const parts = P.split(blob);
assert.strictEqual(parts.length, 9, 'split=' + parts.length + '\n' + parts.join('\n-----\n'));
assert.ok(parts.every(p => P.parse({ text: p, ts: TS })));
// 삼성증권: 상품명이 종목명
x = P.parse({ text: '[삼성증권] 배당금 입금 안내\n홍*동 고객님\n계좌번호 : 7000****-01\n상품명 : KODEX 미국배당다우존스\n입금일 : 2026.12.02\n배당금액 : 52,300원\n세후금액 : 44,250원', ts: TS });
assert.deepStrictEqual([x.broker,x.type,x.name,x.net,x.gross,x.date],['삼성증권','배당금','KODEX 미국배당다우존스',44250,52300,'2026-12-02']);
assert.deepStrictEqual([x.owner,x.acct],['홍*동','7000****-01']);
x = P.parse({ text: '[삼성증권] 분배금 입금\n상품명: 삼성KODEX200TR증권상장지수투자신탁[주식]\n입금액 10,000원', ts: TS });
assert.strictEqual(x.name, 'KODEX200TR증권상장지수투자신탁[주식]'.replace(/증권상장지수.*$/,''));
// 종목코드만 오는 경우 (472150 = TIGER배당커버드콜액티브)
const nhBase = (l) => `[NH투자증권] 분배금 입금 안내\n1111111***1 홍*동 님 계좌로 분배금 입금 안내 드립니다.\n\n1. ${l}\n2. 기준일 : 2026.11.28\n3. 세전금액 : 10,000원\n  세후금액 :8,460원\n  세금합계 : 1,540원\n4. 입금일: 2026.12.02`;
for (const l of ['종목명 : 472150', '종목명 : A472150', '종목코드 : 472150', '종목명 : TIGER 배당프리미엄액티브(472150)']) {
  x = P.parse({ text: nhBase(l), ts: TS }); assert.deepStrictEqual([x.name, x.code, x.net], ['TIGER배당커버드콜액티브', '472150', 8460], l);
}
x = P.parse({ text: nhBase('종목명 : 999990'), ts: TS }); assert.strictEqual(x.name, '종목코드 999990');
x = P.parse({ text: nhBase('종목명 : KODEX 미국배당다우존스'), ts: TS }); assert.strictEqual(x.name, 'KODEX 미국배당다우존스');
// 농협 문자 여러 형식
const nhv = [
  ['[Web발신]\n농협 입금100,000원\n12/04 11:06 111-11-****11 삼성증권 잔액1,000원', 'in', 100000, '삼성증권'],
  ['[Web발신]\nNH농협 출금 30,000원\n12/05 09:10 111-11-****11 홍길동 잔액1,000원', 'out', 30000, '홍길동'],
  ['[NH농협은행] 12/06 10:00 111-11-****11 이체출금 25,000원 김철수 잔액 1,000원', 'out', 25000, '김철수'],
  ['농협 12/07 20:08 111-11-****11 50,000원 입금 홍길동 잔액1,000원', 'in', 50000, '홍길동'],
  ['농협은행 입금 7,000원 12.08 08:30 111-11-****11 이자 잔액1,000원', 'in', 7000, '이자'],
];
for (const [tx, dir, amt, memo] of nhv) { x = P.parse({ text: tx, ts: TS }); assert.ok(x && x.kind === 'bank', tx); assert.deepStrictEqual([x.dir, x.amount, x.memo], [dir, amt, memo], tx); }
// 실제 농협 문자 형식 (숫자·이름 바꿈)
x = P.parse({ text: '농협 입금200,000원\n11/30 11:27 111-12-****11 삼성화재지방 잔액1,000,000원', ts: TS });
assert.deepStrictEqual([x.dir, x.amount, x.memo, x.account, x.date], ['in', 200000, '삼성화재지방', '농협 **11', '2026-11-30 11:27']);
x = P.parse({ text: '농협 출금2,000,000원\n11/27 13:53 222-12-****22 홍길동 잔액1,000,000원', ts: TS });
assert.deepStrictEqual([x.dir, x.amount, x.memo, x.account], ['out', 2000000, '홍길동', '농협 **22']);
// 매수 체결 안내는 배당이 아님 (종목명에 '배당'이 있어도)
for (const tx of [
  '[NH투자증권] 체결안내\n홍*동님\nTIGER배당커버드콜액티브\n매수 1주 13,695원 체결\n2026.01.02',
  '[NH투자증권]\n주식 매수체결\n종목명 : TIGER배당커버드콜액티브\n체결수량 : 1주\n체결금액 : 13,695원',
  '[NH투자증권] 미래에셋TIGER배당커버드콜액티브증권상장지수투자신탁(주식) 매수 체결 13,695원',
]) { x = P.parse({ text: tx, ts: TS }); assert.ok(!x || x.kind === 'skip', tx); }
// 배당금·분배금이라는 말이 없으면 배당 아님
assert.ok(!P.parse({ text: '[NH투자증권] TIGER배당커버드콜액티브 13,695원', ts: TS }));
// 분배금 지급 예정 안내는 제외
assert.strictEqual(P.parse({ text: '[NH투자증권] 분배금 지급 예정 안내\n종목명 : TIGER배당커버드콜액티브\n지급예정일 : 2026.12.03\n예상 분배금 : 1,400,000원', ts: TS }), null);
// 카톡 대화 내보내기 파일
const exp = `삼성카드 님과 카카오톡 대화
저장한 날짜 : 2027-01-03 10:00:00

--------------- 2026년 12월 9일 수요일 ---------------
[삼성카드] [오후 3:24] ${S.samsung}
[삼성카드] [오후 4:01] 삼성1234 이용대금 명세서 안내입니다.
--------------- 2027년 1월 2일 토요일 ---------------
[삼성카드] [오전 12:05] 삼성1234승인 홍*동
9,800원 일시불
01/02 00:04 카카오T택시
누적9,800원`;
assert.ok(P.isKakaoExport(exp));
const km = P.kakaoExport(exp);
assert.strictEqual(km.length, 3);
x = P.parse(km[0]); assert.deepStrictEqual([x.card,x.amount,x.date],['삼성 1234',222000,'2026-12-09 15:24']);
assert.strictEqual(P.parse(km[1]), null);
x = P.parse(km[2]); assert.deepStrictEqual([x.amount,x.merchant,x.date],[9800,'카카오T택시','2027-01-02 00:04']);
// PC·아이폰 형식
const exp2 = `2026. 12. 9. 오후 3:24, 삼성카드 : ${S.samsung}
2026. 12. 10. 오전 9:00, 삼성카드 : 삼성1234승인 홍*동
5,000원 일시불
12/10 09:00 온누리약국
누적5,000원`;
const k2 = P.kakaoExport(exp2);
assert.strictEqual(k2.length, 2); assert.strictEqual(P.parse(k2[1]).merchant, '온누리약국');
console.log('모든 인식 테스트 통과');
