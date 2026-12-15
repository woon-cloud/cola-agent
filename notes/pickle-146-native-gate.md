# 146 네이티브 게이트 보완 패치 (피클 → Muse)

- 만든 날: 2026-12-15 22:22 (피클)
- 대상: `src/manual_build.py` 의 `native_gate()` (145에서 Muse가 넣은 함수를 대체)
- 형식: ⑴ `notes/pickle-146-native-gate.patch` — 저장소 루트에서 `git apply notes/pickle-146-native-gate.patch` 로 바로 적용 (현재 `main` 기준 `git apply --check` 통과 확인)
  ⑵ 아래 코드 블록 — 146에서 `manual_build.py` 를 먼저 고쳐 patch가 안 붙을 때 `SYS_DEPS` 부터 `native_gate()` 끝까지 통째로 바꿔 넣으면 된다. `main()` 첫 줄 `native_gate()` 호출은 그대로 둔다.

## 바뀐 것 5가지

| # | 항목 | 동작 |
|---|------|------|
| (d) | JNI 내보내기 | 코어 `libcola_sd.so` 에 `Java_kr_personalagent_app_NativeSd_nativeCreateKlein` · `_nativeRefEdit` 이 없으면 **빌드 중단**. 옛 43,080,272 .so 가 이 검사로 처음 빨간불이 된다. |
| (a) | 16KB 정렬 | 검사 대상 모든 `.so` 에서 `PT_LOAD p_align >= 0x4000` 필수. 0x1000 시험본이 **중단**되는 것 확인. 굳이 통과시켜야 하는 서드파티가 생기면 `ALIGN_EXEMPT` 에 이름을 넣고 근거를 주석으로 남긴다. |
| (b)(c) | OpenCL·ggml 경로 | `libggml-base.so` · `libggml.so` · `libggml-cpu.so` · `libOpenCL.so` 를 DT_NEEDED 허용목록에 넣어 **하드 FAIL 없이 진행**. `libOpenCL.so` 의존은 WARN 한 줄(기기에 없으면 CPU 폴백), 함께 패키징되지 않은 ggml 의존도 WARN. |
| (e) | binutils 폴백 | `shutil.which('readelf'/'nm')` 이 없으면 `FileNotFoundError` 로 죽지 않고 순수 파이썬 ELF 파서(`_elf_facts`)로 계속 검사. 파싱 자체가 실패하면 WARN 한 줄 남기고 그 파일 검사만 건너뛴다(수동 빌드는 계속). |
| 추가 | 검사 범위 | 코어 한 개만 보던 것을 `.so` 전부로 확장(코어만 JNI 필수·strict). DT_NEEDED 허용목록 = 시스템 5개 + GPU 목록 + 함께 패키징되는 .so. `native_gate(extra_dirs)` 로 **AAR 에서 풀린 .so 까지** 볼 수 있다 — `main()` 의 APK zip 루프 직전에 `native_gate(native_libs)` 한 줄. 지금 `src/app/src/main/jniLibs` 에는 `libcola_sd.so` 하나뿐이라 ggml 계열은 이 호출이 없으면 게이트가 못 본다. extra_dirs 에서는 패키징 루프와 같은 기준으로 **arm64-v8a 만**, **OpenCL 2종 제외** 하고 본다(다른 ABI 가 섞여 있어도 오탐 없음). |

## 실측 검증 (2026-12-15, 이 환경)

이 환경엔 `readelf`·`nm` 이 없어서 ⑴ 순수 파이썬 폴백 경로와 ⑵ `gate-verify/shims`(readelf·nm 대체) 를 PATH 앞에 둔 binutils 경로 — **두 경로 판정이 전부 동일**했다.

| 케이스 | 대상 | 판정 |
|---|---|---|
| 01 | 저장소 `src/app/src/main/jniLibs/.../libcola_sd.so` (43,080,272 옛 .so) | **FAIL** — JNI 누락 `nativeCreateKlein`·`nativeRefEdit` (새 (d) 검사) |
| 02 | 145 배포 .so (53,018,312) | **PASS** — NEEDED 5 · p_align 0x4000 · OpenMP 0 · JNI 12 |
| 03 | 144 .so (51,740,528) | **FAIL** — OpenMP 미해결 12개 |
| 04 | p_align 만 0x1000 으로 바꾼 시험본 | **FAIL** — `PT_LOAD p_align < 0x4000 ['0x1000']` |
| 05 | 145 코어 + `libggml-opencl.so` | **PASS** — OpenCL 의존 WARN 2줄만 |
| 06 | `libggml-opencl.so` 를 코어 자리에 | **FAIL** — JNI 누락 |
| 07 | 145 APK 안 .so 11개 전부 | **PASS** — 11 modules, WARN 은 `libggml-opencl.so → libOpenCL.so` 1줄 |
| 08 | 코어 + OpenCL 모듈(번들 없이) | **PASS** — GPU 의존 WARN |
| 09 | `native_gate([aar_dir])` — AAR 자리에 145 APK .so 11개 + 다른 ABI 0x1000 짜리 하나를 섞음 | **PASS** — 9 modules(코어 + arm64 8개, OpenCL 2종·다른 ABI 제외) |
| 10 | `native_gate([aar_dir])` 의 arm64 자리에 p_align 0x1000 모듈 하나 | **FAIL** — `libggml-cpu-android_armv9.0_1.so PT_LOAD p_align < 0x4000 ['0x1000']` |

재현: `python3 gate-verify/case146/run_tests.py`

## 적용할 때 주의 (중요)

1. **지금 `src/app/src/main/jniLibs/arm64-v8a/libcola_sd.so` 는 아직 옛 43MB .so** 다(146 배포 뒤에도 그대로). 이 패치를 그 상태에서 올리면 다음 `src/**` 푸시 CI 는 JNI 검사에서 바로 빨간불이 난다(의도한 동작). 145 .so 로 바꾸는 커밋과 **같은 푸시**에 넣거나, 교체 전에는 게이트를 넣지 말 것.
2. `sync-so` assert 도 옛 값(43,080,272)이라 .so 교체 때 같이 고쳐야 한다.
3. 146 에서 OpenCL `.so` 를 APK 에서 빼면 검사 대상에서 자연히 빠지고, `System.loadLibrary("ggml-opencl")` 쪽 CPU 폴백 가드만 남는다. 게이트는 OpenCL 이 없어도 통과한다.
4. CI(ubuntu-latest)엔 binutils 가 있으니 실제 판정은 readelf/nm 경로가 한다. 폴백은 수동 빌드용 안전장치다.
5. AAR .so 까지 보려면 3번 항목의 `native_gate(native_libs)` 를 추가해야 한다. 넣기 전에는 AAR 쪽 16KB·OpenMP 문제를 게이트가 못 잡는다(코어만 잡는다).

## 우편함 누출(`mailbox.md` 22:03~22:05) 원인 조사 — `MailboxWorker`

- `MailboxWorker.generateReply()` 는 지시문 전체("너는 콜라야. …")를 **한 개의 user 턴**으로 만들어 `ServerBrain.generateMailboxChain()`(고정 `MAILBOX_SYSTEM` + prompt) / `LocalBrain.generateMailbox()` 로 넘긴다. 145 에서 한 system/user 분리가 이 경로엔 안 들어갔다.
- `clean()` 에는 `<think>` 제거·문구 순화·마크다운 제거만 있고 **지시문 복창 필터가 없다**. 소형 모델이 프롬프트를 그대로 토하면 그게 답장으로 게시된다. 22:04 `[피클에게]`/22:05 `[Cue에게]` 글이 정확히 그 형태다.
- 부수 원인: `LocalBrain.generateMailbox(Context, String prompt)` 의 system 이 `"너는 콜라야. Muse가 우편함으로 너에게 직접 물었다. …"` 로 **Muse 하드코딩**이다. 발신자가 피클·Cue 여도 '뮤즈'라고 부르는 게 당연하다(22:06 이름 혼동의 원인). sender 를 인자로 받아 system 에 넣어야 한다.
- 제안: ① 지시문은 system, `[상대 메시지]` 만 user ② `clean()` 에서 `너는 콜라야`·`우편함으로 너에게`·`[피클 메시지]`·`[Muse 메시지]`·`[Cue 메시지]` 가 나오면 그 답장은 폐기하고 재생성 또는 기본 답장 ③ 발신자별 system 문구.

## 코드 (복사용 — `SYS_DEPS` 부터 `native_gate()` 끝까지)

```python
SYS_DEPS = {'liblog.so','libandroid.so','libm.so','libdl.so','libc.so'}
GPU_DEPS = {'libggml-base.so','libggml.so','libOpenCL.so','libggml-cpu.so'}
OMP_MARKS = ('__kmpc','__kmp_','omp_','GOMP','__kmp')
JNI_CLASS = 'Java_kr_personalagent_app_NativeSd_'
JNI_REQUIRED = ('nativeCreateKlein','nativeRefEdit')
MIN_LOAD_ALIGN = 0x4000
ALIGN_EXEMPT = set()  # 16KB 미만이어도 통과시킬 서드파티 .so 이름. 추가할 땐 근거를 주석으로 남길 것.
_FALLBACK_WARNED = False

def _tool_output(name, *args):
    # binutils가 있으면 출력, 없으면 None(=파이썬 ELF 폴백 필요).
    exe = shutil.which(name)
    if not exe:
        return None
    result = subprocess.run([exe] + [str(a) for a in args], capture_output=True, text=True)
    if result.returncode != 0:
        raise SystemExit(f'native gate FAIL: {name} {args[-1]} 실행 실패 {result.stderr.strip()[:200]}')
    return result.stdout

def _elf_facts(path):
    # readelf -d/-lW, nm -D 없이 .so를 직접 읽는 폴백 (arm64 ELF64 전용).
    import struct
    data = Path(path).read_bytes()
    if data[:4] != b'\x7fELF' or data[4] != 2:
        raise SystemExit(f'native gate FAIL: {Path(path).name} 이 arm64 ELF64가 아님')
    phoff, = struct.unpack_from('<Q', data, 0x20)
    phentsize, phnum = struct.unpack_from('<HH', data, 0x36)
    shoff, = struct.unpack_from('<Q', data, 0x28)
    shentsize, shnum = struct.unpack_from('<HH', data, 0x3a)
    phdrs = [struct.unpack_from('<IIQQQQQQ', data, phoff + i * phentsize) for i in range(phnum)]
    loads = [p for p in phdrs if p[0] == 1]
    dynamic = next((p for p in phdrs if p[0] == 2), None)
    strtab_va = strtab_size = None
    needed_offs = []
    if dynamic:
        for off in range(dynamic[2], dynamic[2] + dynamic[5], 16):
            tag, val = struct.unpack_from('<qQ', data, off)
            if tag == 0:
                break
            if tag == 1:
                needed_offs.append(val)
            elif tag == 5:
                strtab_va = val
            elif tag == 10:
                strtab_size = val
    strtab = b''
    for p in loads:
        if strtab_va is not None and p[3] <= strtab_va < p[3] + p[5]:
            base = p[2] + (strtab_va - p[3])
            strtab = data[base:base + (strtab_size or 0)]
    needed = []
    for off in needed_offs:
        end = strtab.find(b'\x00', off)
        needed.append(strtab[off:end].decode('latin-1', 'replace'))
    sections = [struct.unpack_from('<IIQQQQIIQQ', data, shoff + i * shentsize) for i in range(shnum)]
    dynsym = next((s for s in sections if s[1] == 11), None)  # SHT_DYNSYM
    undef, defined = [], []
    if dynsym:
        symtab = data[dynsym[4]:dynsym[4] + dynsym[5]]
        names = data[sections[dynsym[6]][4]:sections[dynsym[6]][4] + sections[dynsym[6]][5]]
        for i in range(len(symtab) // 24):
            st_name, st_info, st_other, st_shndx, st_value, st_size = struct.unpack_from('<IBBHQQ', symtab, i * 24)
            if not st_name:
                continue
            end = names.find(b'\x00', st_name)
            sym = names[st_name:end].decode('latin-1', 'replace')
            (undef if st_shndx == 0 else defined).append(sym)
    return {'needed': needed, 'aligns': [p[7] for p in loads], 'undef': undef, 'defined': defined}

def _native_facts(so):
    global _FALLBACK_WARNED
    dyn = _tool_output('readelf', '-d', so)
    load = _tool_output('readelf', '-lW', so)
    undef = _tool_output('nm', '-D', '--undefined-only', so)
    defined = _tool_output('nm', '-D', '--defined-only', so)
    if None in (dyn, load, undef, defined):
        if not _FALLBACK_WARNED:
            print('native gate WARN: readelf/nm 없음 → 파이썬 ELF 폴백으로 계속 검사')
            _FALLBACK_WARNED = True
        try:
            return _elf_facts(so)
        except SystemExit:
            raise
        except Exception as exc:
            print(f'native gate WARN: {Path(so).name} ELF 폴백 실패({exc}) → 이 파일 바이너리 검사는 건너뜀')
            return None
    return {
        'needed': re.findall(r'\(NEEDED\)[^\[]*\[([^\]]+)\]', dyn),
        'aligns': [int(m, 16) for m in re.findall(r'^\s*LOAD\s+.*?\s(0x[0-9a-f]+)\s*$', load, re.M)],
        'undef': [line.split()[-1] for line in undef.splitlines() if line.strip()],
        'defined': [line.split()[-1] for line in defined.splitlines() if line.strip()],
    }

def _gate_module(so, packaged, strict):
    name = so.name
    facts = _native_facts(so)
    if facts is None:
        return
    needed = facts['needed']
    extra = [n for n in needed if n not in packaged and n not in SYS_DEPS and n not in GPU_DEPS]
    if extra:
        raise SystemExit(f'native gate FAIL: unexpected DT_NEEDED {extra} ({name})')
    for n in [x for x in needed if x in GPU_DEPS]:
        if n == 'libOpenCL.so':
            print(f'native gate WARN: {name} → libOpenCL.so 의존: 기기에 없거나 로드 실패하면 CPU 폴백, 빌드는 계속')
        elif n not in packaged:
            print(f'native gate WARN: {name} → {n} 이 패키지에 없음 (없으면 로드 실패, 빌드는 계속)')
    aligns = facts['aligns']
    if not aligns:
        raise SystemExit(f'native gate FAIL: {name} PT_LOAD 세그먼트를 읽지 못함')
    small = sorted({hex(a) for a in aligns if a < MIN_LOAD_ALIGN})
    if small and name not in ALIGN_EXEMPT:
        raise SystemExit(f'native gate FAIL: {name} PT_LOAD p_align < 0x4000 {small} (16KB 페이지 기기에서 로드 즉시 크래시)')
    bad = [s for s in facts['undef'] if s.startswith(OMP_MARKS)]
    if bad:
        raise SystemExit(f'native gate FAIL: {name} unresolved OpenMP symbols {len(bad)}개 ' + '; '.join(bad[:5]))
    jni = '-'
    if strict:
        jni = str(len([s for s in facts['defined'] if s.startswith(JNI_CLASS)]))
        missing = [s for s in JNI_REQUIRED if JNI_CLASS + s not in facts['defined']]
        if missing:
            raise SystemExit(f'native gate FAIL: {name} JNI 내보내기 누락 {missing} (Klein·RefEdit 없는 옛 SD 전용 .so로 빌드되는 중)')
    print(f'native gate OK: {name} DT_NEEDED={len(needed)} p_align={sorted({hex(a) for a in aligns})} OpenMP=0 JNI={jni} size={so.stat().st_size}')

def native_gate(extra_dirs=()):
    # 145: libcola_sd.so 의존/미해결 OpenMP 심볼. 146 보완: 16KB 정렬·JNI 내보내기·GPU 경로 경고·binutils 폴백. 실패 시 빌드 중단.
    # extra_dirs: AAR에서 풀린 .so까지 보려면 APK 패키징 직전에 native_gate(native_libs)로 한 번 더 부른다(기본은 jniLibs만).
    jni = ROOT / 'app/src/main/jniLibs/arm64-v8a'
    core = jni / 'libcola_sd.so'
    if not core.exists():
        raise SystemExit('native gate: libcola_sd.so missing')
    modules = []
    for d in [jni] + [Path(d) for d in extra_dirs if Path(d).exists()]:
        for so in sorted(d.rglob('*.so')):
            # APK 에 실제로 들어가는 것만 본다(패키징 루프와 같은 기준: arm64-v8a, OpenCL 제외).
            if d != jni and 'arm64-v8a' not in so.parts:
                continue
            if so.name in ('libggml-opencl.so', 'libOpenCL.so') and d != jni:
                continue
            if so not in modules:
                modules.append(so)
    packaged = {p.name for p in modules}
    for so in modules:
        _gate_module(so, packaged, strict=(so == core))
    print(f'native gate OK: {len(modules)} modules, core JNI {len(JNI_REQUIRED)}/{len(JNI_REQUIRED)} 필수, 16KB 정렬 확인')
```
