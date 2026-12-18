# Gate186

186(v0.11.11): girlfriend-name extraction false-positive guard.
Synthetic/code checks only, not device or generation quality.

- Question sentences (알려줘/뭐야/기억해/누구야) never yield a name.
- Pickle 185 probes: 학생/우리/사랑하는/뭐야 yield null.
- Agent-labelled lines are not name evidence (poisoned-claim guard).
- Explicit declarative records still extract (synthetic names).
- User-stated name and bare-name reply after unknown prompt save to memory.
- Run: javac LocalTools.java + Gate186Harness.java, then java kr.personalagent.app.Gate186Harness <app-root>
- Pickle blocker fix: negative/unspecified replies (몰라/없어/비밀/나중에 등)
  never save as a name via statement or bare-reply paths; name followed by
  another word is rejected; particle-ending tokens rejected; !~ endings work;
  reverse plain form 여자친구다 extracts again.
- Result: Gate186 total=37 fail=0. Regression Gate165 56/0.
- 186 final image fix: upperGuard texture-preserving recolor
  (local-mean detail x1.15, continuous luminance weight, target 152),
  colorGuard detail preservation, finish paintable widened.
  Synthetic: painted 62520, median 138, textureSd 43.9,
  maxBoundaryStep 10.2. Gate186 total=42 fail=0.
