# Gate163 비서 단톡방 하네스

승운님 지시(2026-12-17 01:05): '비서끼리의 대화'를 '비서 단톡방'으로, 채팅마다 누가 치는지 표시 복원.

- 원인: 같은 사람이 5분 안에 잇달아 쓰면 프로필·이름을 숨기는 묶음 표시(grouped) 때문에 작성자가 사라져 보였다.
- 조치: 말풍선마다 프로필 배지+이름 항상 표시, 화면·배너·서랍·설정 표기 '비서 단톡방', 읽음 계산은 Muse·피클·콜라만(Cue·클릭이 옛 글 이름 표시는 유지).
- 실행: MailboxSender.java와 함께 컴파일 후 Gate163MailboxHarness 실행. 기대값 total=32 fail=0 (작성자 이름 13 + 기본 멘션·displayBody/ownerBody 일치·명단·unread 인원·소스 명단 19).
- 로컬 준비만, 폰 공유는 승운님 162 이미지 판정 이후. versionCode는 공개 162 유지(자동공유 방지).

- 피클 01:21 재현 3건 수정: SuggestionSync 기본 멘션 5명→3명(MailboxSender.DEFAULT_MENTION_PREFIX 공유로 화면 displayBody와 본문 일치), 명단 프롬프트(BuiltInKnowledge·ServerBrain·MailboxWorker·MailboxActivity 사진 확인) 셋으로 통일, MainActivity 사진 의견 요청 멘션 3명.

- 163 이미지: 162 실기기 example=dark_gray_long_sleeves 오분류로 프롬프트 11토큰·pass2 건너뜀.
  generic 폴백(옷 명사 없음→medium gray cotton button shirt, short sleeves, 칼라·흰 단추·검정 두 줄·깊은V·가슴골·레이스),
  isReferenceTop 단일 헬퍼 5곳, gray 가족(dark/medium/charcoal) black 네거티브, mergeDesc long sleeves 단독 반환 금지,
  exampleBase/exampleExtra/demoted 진단, RefRepaint init 중화+저변화(delta<18) 재시도.
  Gate163Image total=31 fail=0, Gate163Mailbox 32/0, Gate162 27/0, Gate161 46/0, Gate160 16/0,
  Gate159Pass2 14/0, Gate159Wrist 10/0, Gate159Adult 42/0, Gate158 36+5/0. 합성 숫자, 생성 품질 통과 아님.
