# Gate186

186(v0.11.11): girlfriend-name extraction false-positive guard.
Synthetic/code checks only, not device or generation quality.

- Question sentences (알려줘/뭐야/기억해/누구야) never yield a name.
- Pickle 185 probes: 학생/우리/사랑하는/뭐야 yield null.
- Agent-labelled lines are not name evidence (poisoned-claim guard).
- Explicit declarative records still extract (synthetic names).
- User-stated name and bare-name reply after unknown prompt save to memory.
- Run: javac LocalTools.java + Gate186Harness.java, then java kr.personalagent.app.Gate186Harness <app-root>
- Result: Gate186 total=30 fail=0. Regression Gate166 26/0, Gate167 24/0,
  Gate185 35 total fail=1 (old version literal only).
