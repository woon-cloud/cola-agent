# Gate198 (198, v0.11.23) 이미지 후처리 단계별 진단 경로

합성·소스 검증이며 실기기 통과가 아니다. 생성 품질 판정이 아니다.

- GPT 의견(cola-agent-dev 이슈 #5 댓글 7838442026)과 펩시 패스별 계측 제안(7838428961) 수용.
- 생성 모델·seed·마스크·프롬프트·후처리 강도는 바꾸지 않았다. 프롬프트 토큰 추가 없음.
- scaffoldFill(P2 포함) → lowerGuard175 → upperGuard176 → colorGuard177 → finish173 → propGuard181 각 단계 전후를 기기 내부에서만 비교해 기록 복사에 숫자만 남긴다: 변경 픽셀·비율, 마스크 밖 변경, 페더 구간 변경, 경계 휘도 점프 전후, 평탄 영역 비율 전후(증가 시 경고), 국소 명암 상관, 휘도차, 단계별 ms.
- pass198: p1·p2 샘플링 호출 횟수와 실측 시간, 후처리 총시간 분리 표기.
- 중간 이미지는 저장소·서버로 보내지 않는다. 사진 공유 없음.
- 197(v0.11.22) 협업 화면 보완과 변경 범위를 섞지 않았다(이미지 진단 파일만 변경).

실행: `javac -encoding UTF-8 -d /tmp/gate198 app/src/main/java/kr/personalagent/app/PostDiag198.java tests/Gate198Harness.java && java -cp /tmp/gate198 kr.personalagent.app.Gate198Harness .`
결과: Gate198 16/0. 회귀 Gate194 28/0·Gate195 18/0·Gate196 20/0·Gate197 11/1(198 버전 핀 1건만).
미검증(실기기): 실제 사진 1판에서 post198·pass198 숫자가 기록 복사에 남는지, 단계별 마스크 밖 변경과 평탄 증가 여부.
