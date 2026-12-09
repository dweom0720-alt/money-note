# 작업 규칙 (Claude용)
- 사용자는 비개발자. 수정 요청 시 Claude가 코드를 고쳐 main에 바로 push → GitHub Actions가 APK 빌드 → Releases 게시 → 사용자는 Obtainium으로 업데이트.
- push 후 반드시 Actions 결과를 확인하고, 실패 시 로그 보고 고쳐서 다시 push.
- 서명 키(app/moneynote.keystore)는 절대 바꾸지 말 것(바꾸면 업데이트 설치가 안 됨).
- **인터넷 권한(INTERNET) 추가 금지.** 금융 내역은 폰 밖으로 나가면 안 됨. 외부 라이브러리·CDN·분석도구 추가 금지.
- 저장소는 공개: 실제 문자 원문·카드번호·계좌번호·금액을 코드/테스트에 넣지 말 것. 테스트는 숫자·이름을 바꾼 가짜 문자로.
- 새 문자 형식 추가: app/src/main/assets/parser.js 수정 + test/parser.test.js에 가짜 샘플 추가 → `node test/parser.test.js` 통과 확인.
- 자동수집 대상 판별(Java): MoneyListener.isFinancial — 새 금융사 추가 시 여기 FIN 규칙도 함께 수정.
- 은행 잔액은 표시하지 않음(사용자 요청). 같은 카드사의 카드는 카드번호/카드명별로 구분.
- 사용자 안내는 한국어 개조식으로.

## 구조
- MoneyListener.java: 카톡(com.kakao.talk)·문자 앱 알림 중 금융 알림만 저장
- Store.java: 앱 내부 저장소(raw.jsonl, prefs.json)
- MainActivity.java: WebView + JS 연결(App.*), 문자함 가져오기, 복사·카톡 공유, CSV 저장
- assets/index.html: 화면(카드·입출금·배당·설정), assets/parser.js: 문자 인식
