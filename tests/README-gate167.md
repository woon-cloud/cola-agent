# Gate167 (2026-12-17)
승운님 지시: 이미지 엔진 교체, 인페인팅+일반 생성 둘 다, 저장공간 더 써도 됨.
- 인페인팅: Realistic Vision V6.0 B1 inpainting fp16 safetensors 2,136,906,350B,
  9채널 헤더 [320,9,3,3] 실측, sd-cli 직접 로드 384px 8스텝 완주 302.4초,
  SHA-256 d939cbdb... HF LFS 해시 일치. OpenRAIL-M, SG161222 크레딧.
  CyberRealistic은 Civitai 로그인 필수(401)라 제외.
- 일반: second-state RV6.0 B1 Q4_0 GGUF 1,570,410,496B, 4채널, txt2img
  256px 8스텝 완주 122.1초, SHA-256 04b3a83f... LFS 일치.
- 구조: modelForPurpose 목적별 분리, selectedModel 고정 해제, 옛 SD1.5
  파일은 새 모델 받기 전 폴백, 다운로드 SHA 검증.
검증: Gate167 total=24 fail=0, 빌드 APK_READY 167/0.10.92.
합성 숫자이며 생성 품질·실기기 통과 아님.
