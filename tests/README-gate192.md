# Gate192 (192, v0.11.17) B단계: Plan 객체

합성 검증이며 실기기 통과가 아니다. GPT 검토 전이라 폰 공유하지 않는다.
피클은 이 업무에서 제외됐다.

- 신규 `Plan.java`: 불변 계획 객체. planId·version·parentPlanId·taskId·
  createdAt·goal·successCondition·abortCondition·steps·createdBy·
  modelVersion(모르면 빈 값)·replanReason. Step은 stepId·toolId·args·
  precondition·completionCondition·risk·retryPolicy·timeoutMs·
  idempotencyKey·dependsOn. 완료조건 없는 단계, 미등록 도구, 중복 stepId,
  미래·순환 의존, 위험 작업 자동 재시도는 계획 단계에서 차단한다.
- 신규 `Planner.java`: 계획 수립·재계획 전담. 최초 계획 v1(목표·성공조건·
  중단조건), 제안 도구 편입과 재계획은 기존 계획을 덮어쓰지 않고
  planVersion+1·parentPlanId 새 버전을 반환한다. 단계 완료조건은
  ToolRegistry 검증법에서 도출한다(모델 설명은 완료 근거가 아니다).
- 신규 `Orchestrator.java`: 실행 순서·상태·중단·재개 전담. 단계별 판정
  상태, 이미 검증된 변경·위험 작업 재실행 차단, 중복 차단, 실패 시
  재계획/중단 판정(재계획 상한 3회), 최종 보고 판정(미검증·실패 단계가
  남으면 완료로 세지 않음). 계획 내용은 결정하지 않는다.
- `ExperienceIds.forStep`: 임시 planId 대신 실제 계획 버전·단계 ID를 싣는다.
- `WorkCards.recordPlan`: 카드 JSON에 plans[]·planId·planVersion만 추가
  (기존 카드 호환, AgentDb 스키마 변경 없음). 같은 버전 재기록은
  덮어쓰지 않아 계획 이력이 보존된다.
- `MainActivity` 최소 연결: 루프 시작 시 최초 계획 기록, 제안 도구마다
  단계 편입·Orchestrator 판정, 실패·중단 시 재계획 버전 생성, 다음
  프롬프트에 계획 버전·성공조건·중단조건·재계획 사유 전달.
- 변경 없음: AgentDb 스키마, 예약·알람(190), 이미지 엔진, 두뇌 라우팅,
  UI, 중복 차단·위험 작업 보호(191 규칙 유지).

실행: `javac -encoding UTF-8 -d /tmp/gate192 app/src/main/java/kr/personalagent/app/ToolRegistry.java app/src/main/java/kr/personalagent/app/Verifier.java app/src/main/java/kr/personalagent/app/ExperienceIds.java app/src/main/java/kr/personalagent/app/ToolLoop187.java app/src/main/java/kr/personalagent/app/Plan.java app/src/main/java/kr/personalagent/app/Planner.java app/src/main/java/kr/personalagent/app/Orchestrator.java tests/Gate192Harness.java && java -cp /tmp/gate192 kr.personalagent.app.Gate192Harness .`

결과: Gate192 81/0. 회귀 Gate191 170/2(버전 핀 1건 + ExperienceIds.forTool→
forStep 의도 교체 1건), Gate190 60/1·Gate189 44/1(각 버전 핀만).
미검증(실기기): 계획 버전이 작업 카드에 쌓이는지, 실패 후 재계획 버전과
대안 실행, 이름 질문·예약 회귀, 중복 실행 차단.

## GPT 배포 차단 수정 (192 유지, 폰 배포·C단계 보류)
- Orchestrator ABORT/NEEDS_USER 종료 상태: 이후 begin/complete도 같은 판정,
  MainActivity 루프 즉시 중단(도구 실행 없음).
- finish() 판정을 최종 응답·작업 카드에 반영: 미실행·미검증=확인 필요,
  실패·차단·중단=실패, 거짓 완료 문구 차단. 같은 idempotencyKey가 나중에
  VERIFIED면 이전 실패 해소.
- 작업 전체 도구 이력: MainActivity signatureAttempts192 + Orchestrator
  attemptsByKey로 A-B-A 반복·위험·변경 중복·자동 재시도 차단.
- NEEDS_USER 시 승인·직접 조작 전까지 후속 실행 중단.
- ExperienceIds.idempotencyKey를 Plan.Step 키(taskId:시그니처)와 일치,
  시도·계획 버전이 바뀌어도 동일.
- WorkCards.recordPlan: 카드 못 찾으면 빈 JSON으로 덮지 않음, 조립 실패 시
  부분 기록 금지, modelVersion·dependsOn·backoffMs 필드 보완.
- 재현 테스트 24건 추가: Gate192 105/0.
- 회귀: Gate189 44/1·Gate190 60/1(각 버전 핀만), Gate191 170/3
  (버전 핀 + forTool→forStep 의도 교체 + idempotencyKey 체계 의도 교체).
- 전체 빌드 성공: badging 192/v0.11.17, APK 40,557,253바이트,
  SHA-256 bfa63698594711957af0e695c609b06c8039810c4a9ce9f426f1a21e8e998d4b.
  합성·빌드 숫자이며 실기기 통과가 아니다. 폰 배포하지 않았다.

## GPT 재검토 추가 실패 4건 수정 (192 유지, 배포·C단계 보류)
- finish() 시간 순서: 실패·미검증 뒤 VERIFIED만 해소하고, 과거 VERIFIED 뒤
  같은 키 실패·미실행은 미완료로 남는다.
- 최대 단계·목표 미확인: markGoalUnconfirmed로 NEEDS_USER 종료 상태가 되어
  전부 검증돼도 DONE이 아니며 이후 실행도 차단된다. 최종 답변은 모델 성공
  주장에 경고를 덧붙이지 않고 판정 문구로 교체한다.
- 예약 자동 보정: ABORT·NEEDS_USER·사용자 취소 뒤 추가 도구 실행 금지.
  정상 경우에만 Planner 단계 편입→Orchestrator begin→executeTool→Verifier→
  complete→작업 카드 기록을 거친다. 직접 예약 요청 경로는 유지한다.
- Plan.Step 위험도 하한: ToolRegistry.riskOf(tool,args)보다 낮게 지정하면
  생성 단계에서 차단한다(인자 위험 단어 승격 포함).
- 의존 미검증 REPLAN도 noteReplan을 거쳐 재계획 상한 3회에 포함된다.
- WorkCards 전 갱신 경로 보호: CARD_LOCK + mutate 단일 경로, 기존 카드
  조회 실패·JSON 손상·조립 예외 시 저장하지 않아 attempts·plans·events가
  부분 JSON으로 덮이지 않는다. 동시 갱신은 잠금 안에서 최신본을 다시 읽는다.
- 재현 테스트 23건 추가: Gate192 128/0.
- 회귀 Gate189 44/1·Gate190 60/1(버전 핀만), Gate191 170/3
  (버전 핀, forTool→forStep, 키 체계 의도 교체).
- 전체 빌드 성공 badging 192/v0.11.17, APK 40,561,349바이트,
  SHA-256 5bebbe73b9699b2c129a1d252cceb2591ee8a0cc69a91143c6cbb8a5bdf480f2.
  합성·빌드 숫자이며 실기기 통과가 아니다. 폰 배포하지 않았다.

## GPT 재검토 사용자 취소 차단 수정 재검토 요청
Gate192 128/0·독립 테스트 8/0 이후 남은 사용자 취소 문제를 수정했다.
폰 배포와 C단계는 계속 보류 중이며 피클은 제외됐다.

- isWorkCancelled(workId): workId != 0 기준으로 양수 작업 카드와 음수
  일반 대화 모두 취소 처리한다. cancelled192의 workId > 0 조건 제거.
- 실행 루프: 단계 시작, 모델 응답 직후, generic 재시도 응답 직후,
  도구 실행 직전, 행동 후 관찰 뒤에 취소 여부를 검사해 취소 뒤 새
  도구가 실행되지 않는다.
- 예약 자동 보정: 음수 ID 취소도 차단하고, begin 이후 executeTool
  직전에 다시 검사한다.
- NanoAgent 비동기: generate 전, onResult/onError 콜백, executor 안
  executeTool 직전에 취소 여부를 검사한다.
- InterruptedException: 루프·관찰 sleep에서 interrupt 상태를 복원하고
  취소로 마감한다. 무시(ignored)하지 않는다.

검증: Gate192 141/0(취소 재현 13건 추가), 회귀 Gate189 44/1·
Gate190 60/1(버전 핀만), Gate191 170/3(버전 핀·의도 교체 2건).
전체 빌드 성공 badging 192/v0.11.17, APK 40,561,349바이트,
SHA-256 c6f13f90594b58ab1c3a56c261adbe893dc2edac95c832658a993bf711052061.
합성·빌드 숫자이며 실기기 통과가 아니다.

변경 파일: MainActivity.java, tests/Gate192Harness.java,
tests/README-gate192.md, GPT-REVIEW-192.md. 다른 기능은 변경하지 않았다.

재검토 요청: 양수·음수 ID 취소 뒤 일반 루프·예약 보정·NanoAgent
경로에서 새 도구 실행이 없는지 확인하고 배포 차단 있음/없음을 먼저
말해 달라.
