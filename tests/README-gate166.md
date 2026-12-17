# Gate166 (2026-12-17)

승운님 결정: 큰두뇌 Qwen3.5-9B 삭제, Qwen3.5-4B 하나로 통합.
전제: 공개 165/v0.10.90, Kanana 이미 제거·작은두뇌 기본 4B·2B 폴백 유지·
서버 두뇌 5개 유지.

166 조치:
- LocalBrain: 9B URL·modelFile·ready9·download()·chooseBig 분기 제거.
  후보를 [4B, (선택 시 Gemma), 2B/옛4B 폴백] 하나로 통일해 어려운 질문·
  도구 단계도 같은 4B가 맡는다. ready()는 readyFast만.
- 설정: 폰두뇌 줄·다이얼로그에서 큰두뇌 받기 제거, 두뇌 모드 5→4선택지
  (auto/phone/server/fast). AFS ACTION_DOWNLOAD_BRAIN 경로 제거.
- 옛 brain_mode=big는 LocalBrain.brainMode 정규화+EngineSweep 이관으로
  fast(폰 두뇌만)로 읽는다. 모드 읽는 곳(Main/MailboxWorker/Learn/Admin)
  전부 정규화 경유.
- "큰두뇌로 해줘"는 4B 통합 안내+폰두뇌 모드로 답하고, 두뇌 상태 즉답·
  내장 지식·다운로드 완료 알림 문구를 4B 통합으로 정리.
- EngineSweep 166: 대체 4B(brain_qwen4 또는 옛 4B 파일) 준비 확인 후에만
  brain9.gguf(+.part) 삭제해 용량 회수. 준비 전이면 파일 유지·다음 실행
  재시도(모드 이관은 먼저). 대화·기억·사진 무관.
- 남은 "큰두뇌" 문자열은 주석·통합 안내·옛 명령 인식·마이그레이션뿐이다.
  brain9.gguf 문자열은 EngineSweep 삭제 대상에만 남는다.

검증(Muse): Gate166 total=26 fail=0, Gate165 total=56 fail=0 회귀,
빌드는 버전 올리기 전 코드로 APK_READY 40,114,885바이트.
합성 숫자이며 생성 품질 통과가 아니다. 실기기 확인이 남아 있다.
