# Gate164 (2026-12-17 04시 작업)

163 실기기 판정: 흰 긴소매 셔츠, 회색·반소매·가슴골 없음, 단추 양쪽 기둥, 합성 사각 경계.
진단: example 분석은 맞았으나 dark gray→medium gray 강등, 줄무늬 토큰 소실,
init 단색 중화가 긴소매 실루엣을 조건으로 주고 pass2도 중화해 중앙 셔츠 재생성.

164 조치:
- 이미지: init 레이아웃 스캐폴드(V 피부·전완 피부·중앙 플래킷선), pass2 중화 끄기,
  dark gray 명도 유지, 채움색 어둡게 보상(medium 158→122, dark 96→78),
  stripe는 분석기 신호 있을 때만, p1/p2 지표·시드 진단 분리.
- 설정: 폰 두뇌 1줄+다이얼로그(모드 5선택지), 서버 두뇌 접힌 1줄, 사진 이미지 엔진 1줄,
  상태 카드 중복 그리드 제거.
- Klein Java 경로 제거(파일 삭제, .so 심볼은 다음 네이티브 빌드), EngineSweep 164 정리
  (filesDir/klein 삭제, klein_trial 제거).
- 두뇌: Qwen3.5-4B 시험 준비(brain_qwen4.gguf, 2,583,221,408B, SHA 검증,
  enable_thinking=false 분기, /no_think 금지, 시험 토글 기본 꺼짐). 통합은 측정 후.
- 이미지 모델 교체는 9채널 헤더·라이선스·GGUF 변환·폰 완주 확인 전이라 보류.

검증(Muse): Gate164 total=22 fail=0, Gate163Mailbox 32/0, Gate160 16/0,
빌드 APK_READY 164/0.10.89. Gate159Pass2/Gate161/Gate162의 실패는
164에서 의도적으로 바꾼 기대값(dark→medium 강등, light gray 앞배치 등)이
옛 하네스에 남아 있는 것으로, 동작 출력은 short sleeves·gray 유지로 확인함.
합성 숫자이며 생성 품질 통과가 아니다. 실기기 판정이 남아 있다.
