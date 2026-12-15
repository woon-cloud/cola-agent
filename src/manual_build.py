#!/usr/bin/env python3
import copy, os, re, shutil, subprocess, sys, zipfile
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent
HOME = Path.home()
SDK = Path(os.environ.get('ANDROID_SDK_ROOT') or os.environ.get('ANDROID_HOME') or (HOME / 'workspace/android-sdk'))
BUILD_TOOLS = SDK / 'build-tools/36.0.0'
ANDROID_JAR = SDK / 'platforms/android-36/android.jar'
JAVA_HOME = Path(os.environ.get('JAVA_HOME') or (HOME / 'workspace/tools/jdk-17'))
BUILD = ROOT / 'build/manual'
DEPS_FILE = ROOT / 'manual-deps.txt'
APP_ID = 'kr.personalagent.app'
_gradle = (ROOT / 'app/build.gradle.kts').read_text() if (ROOT / 'app/build.gradle.kts').exists() else ''
VERSION_CODE = (re.search(r'versionCode\s*=\s*(\d+)', _gradle).group(1) if re.search(r'versionCode\s*=\s*(\d+)', _gradle) else '1')
VERSION_NAME = (re.search(r'versionName\s*=\s*"([^"]+)"', _gradle).group(1) if re.search(r'versionName\s*=\s*"([^"]+)"', _gradle) else '0.0.0')
ANDROID_NS = 'http://schemas.android.com/apk/res/android'
ET.register_namespace('android', ANDROID_NS)
ET.register_namespace('tools', 'http://schemas.android.com/tools')

def run(cmd, **kwargs):
    os.environ['JAVA_HOME'] = str(JAVA_HOME)
    os.environ['PATH'] = str(JAVA_HOME / 'bin') + os.pathsep + os.environ.get('PATH', '')
    label = ' '.join(str(c) for c in cmd)
    print('+', label[:240] + ('…' if len(label) > 240 else ''))
    result = subprocess.run([str(c) for c in cmd], text=True, **kwargs)
    if result.returncode != 0:
        raise SystemExit(result.returncode)
    return result

def download_missing():
    missing = [
        ('androidx.lifecycle','lifecycle-common','2.6.2','jar'),
        ('androidx.appcompat','appcompat-resources','1.6.1','aar'),
    ]
    deps = [Path(line.strip()) if Path(line.strip()).exists() else ROOT / 'manual-deps' / Path(line.strip()).name for line in DEPS_FILE.read_text().splitlines() if line.strip()]
    for group, artifact, version, ext in missing:
        filename = f'{artifact}-{version}.{ext}'
        out = ROOT / 'manual-deps' / filename
        if not out.exists():
            url = f"https://dl.google.com/dl/android/maven2/{group.replace('.','/')}/{artifact}/{version}/{filename}"
            run(['curl','-L','--fail','-o',out,url])
        if out not in deps:
            deps.append(out)
    DEPS_FILE.write_text('\n'.join(str(d) for d in deps) + '\n')
    return deps

def native_gate():
    # 145 피클 게이트: libcola_sd.so 의존/미해결 OpenMP 심볼 검사. 실패 시 빌드 중단.
    so = ROOT / 'app/src/main/jniLibs/arm64-v8a/libcola_sd.so'
    if not so.exists():
        raise SystemExit('native gate: libcola_sd.so missing')
    dyn = subprocess.run(['readelf','-d',str(so)], capture_output=True, text=True).stdout
    needed = re.findall(r'\(NEEDED\)[^\[]*\[([^\]]+)\]', dyn)
    allowed = {'liblog.so','libandroid.so','libm.so','libdl.so','libc.so'}
    extra = [n for n in needed if n not in allowed]
    if extra:
        raise SystemExit(f'native gate FAIL: unexpected DT_NEEDED {extra}')
    syms = subprocess.run(['nm','-D','--undefined-only',str(so)], capture_output=True, text=True).stdout
    bad = [l for l in syms.splitlines() if '__kmpc' in l or ' omp_' in l or 'GOMP' in l]
    if bad:
        raise SystemExit('native gate FAIL: unresolved OpenMP symbols ' + '; '.join(bad[:5]))
    print(f'native gate OK: DT_NEEDED={needed} undefined OpenMP=0 size={so.stat().st_size}')

def main():
    native_gate()
    deps = download_missing()
    if BUILD.exists():
        shutil.rmtree(BUILD)
    (BUILD / 'aars').mkdir(parents=True)
    (BUILD / 'compiled').mkdir()
    (BUILD / 'gen').mkdir()
    (BUILD / 'classes').mkdir()
    (BUILD / 'dex').mkdir()

    jars = []
    res_dirs = []
    aar_manifests = []
    extra_packages = []
    assets = []
    native_libs = []
    exclude_names = {
        'collection-1.4.2.jar',
        'annotation-1.8.1.jar',
        'kotlinx-coroutines-core-1.7.3.jar',
        'kotlin-stdlib-common-1.8.22.jar',
        'listenablefuture-1.0.jar',
        'kotlin-stdlib-jdk8-1.5.0.jar',
        'kotlin-stdlib-jdk7-1.5.0.jar',
    }
    for dep in deps:
        if dep.name in exclude_names:
            continue
        if dep.suffix == '.jar':
            jars.append(dep)
        elif dep.suffix == '.aar':
            out = BUILD / 'aars' / dep.stem
            out.mkdir(parents=True)
            with zipfile.ZipFile(dep) as zf:
                zf.extractall(out)
            if (out / 'classes.jar').exists():
                jars.append(out / 'classes.jar')
            for jar in (out / 'libs').glob('*.jar') if (out / 'libs').exists() else []:
                jars.append(jar)
            if (out / 'res').exists() and any((out / 'res').iterdir()):
                res_dirs.append(out / 'res')
            if (out / 'AndroidManifest.xml').exists():
                aar_manifests.append(out / 'AndroidManifest.xml')
                try:
                    pkg = ET.parse(out / 'AndroidManifest.xml').getroot().attrib.get('package')
                    if pkg and pkg != APP_ID:
                        extra_packages.append(pkg)
                except Exception:
                    pass
            if (out / 'assets').exists():
                assets.append(out / 'assets')
            if (out / 'jni').exists():
                native_libs.append(out / 'jni')

    # 앱 자체 네이티브 라이브러리 (전용 img2img JNI 등)
    app_assets = ROOT / 'app/src/main/assets'
    if app_assets.exists():
        assets.append(app_assets)
    app_jni = ROOT / 'app/src/main/jniLibs'
    if app_jni.exists():
        native_libs.append(app_jni)

    # Merge manifests: app manifest is base, add permissions and application children from AARs.
    app_manifest_path = ROOT / 'app/src/main/AndroidManifest.xml'
    tree = ET.parse(app_manifest_path)
    root = tree.getroot()
    root.attrib['package'] = APP_ID
    # version attrs for aapt2 manual link
    root.attrib[f'{{{ANDROID_NS}}}versionCode'] = VERSION_CODE
    root.attrib[f'{{{ANDROID_NS}}}versionName'] = VERSION_NAME
    application = root.find('application')
    existing_permissions = {e.attrib.get(f'{{{ANDROID_NS}}}name') for e in root.findall('uses-permission')}
    existing_components = set()
    for child in list(application):
        name = child.attrib.get(f'{{{ANDROID_NS}}}name')
        existing_components.add((child.tag, name))
    for manifest in aar_manifests:
        try:
            dep_root = ET.parse(manifest).getroot()
        except Exception as e:
            print('manifest parse skip', manifest, e)
            continue
        for perm in dep_root.findall('uses-permission'):
            name = perm.attrib.get(f'{{{ANDROID_NS}}}name')
            if name and name not in existing_permissions:
                root.insert(0, copy.deepcopy(perm))
                existing_permissions.add(name)
        dep_app = dep_root.find('application')
        if dep_app is None:
            continue
        for child in list(dep_app):
            if child.tag not in ('activity','activity-alias','service','receiver','provider','meta-data','uses-library'):
                continue
            elem = copy.deepcopy(child)
            # Replace applicationId placeholders
            for node in elem.iter():
                for key, value in list(node.attrib.items()):
                    if isinstance(value, str):
                        node.attrib[key] = value.replace('${applicationId}', APP_ID)
                if node.text:
                    node.text = node.text.replace('${applicationId}', APP_ID)
            name = elem.attrib.get(f'{{{ANDROID_NS}}}name')
            # meta-data may repeat names with different values; keep first
            key = (elem.tag, name)
            if key in existing_components:
                continue
            application.append(elem)
            existing_components.add(key)
    merged_manifest = BUILD / 'AndroidManifest.xml'
    tree.write(merged_manifest, encoding='utf-8', xml_declaration=True)

    # Compile resources
    aapt2 = BUILD_TOOLS / 'aapt2'
    flat_files = []
    app_res = ROOT / 'app/src/main/res'
    all_res = [app_res] + res_dirs
    for i, res in enumerate(all_res):
        out_dir = BUILD / 'compiled' / str(i)
        out_dir.mkdir()
        cmd = [aapt2, 'compile', '--dir', res, '-o', out_dir]
        if i == 0:
            cmd.append('--no-crunch')  # 히어로 PNG 원본 해시 보존(피클 대조용)
        run(cmd)
        flat_files.extend(sorted(out_dir.glob('*.flat')))

    unsigned = BUILD / 'unsigned.apk'
    link_cmd = [aapt2, 'link', '-o', unsigned, '-I', ANDROID_JAR,
                '--manifest', merged_manifest,
                '--java', BUILD / 'gen',
                '--auto-add-overlay',
                '--min-sdk-version', '26',
                '--target-sdk-version', '36',
                '--version-code', VERSION_CODE,
                '--version-name', VERSION_NAME]
    if extra_packages:
        link_cmd += ['--extra-packages', ':'.join(sorted(set(extra_packages)))]
    link_cmd += flat_files
    run(link_cmd)

    # Compile Java
    sources = []
    for base in [ROOT / 'app/src/main/java', BUILD / 'gen']:
        sources.extend(str(p) for p in base.rglob('*.java'))
    sources_file = BUILD / 'sources.txt'
    sources_file.write_text('\n'.join(sources) + '\n')
    classpath = ':'.join([str(ANDROID_JAR)] + [str(j) for j in jars])
    javac = JAVA_HOME / 'bin/javac'
    run([javac, '-encoding', 'UTF-8', '-source', '17', '-target', '17',
         '-classpath', classpath, '-d', BUILD / 'classes', f'@{sources_file}'])

    # Dex
    classes_jar = BUILD / 'classes.jar'
    run([JAVA_HOME / 'bin/jar', 'cf', classes_jar, '-C', BUILD / 'classes', '.'])
    d8 = BUILD_TOOLS / 'd8'
    dex_inputs = [classes_jar] + jars
    run([d8, '--lib', ANDROID_JAR, '--min-api', '26', '--output', BUILD / 'dex'] + dex_inputs)

    # Add dex/assets/jni to APK
    with zipfile.ZipFile(unsigned, 'a', compression=zipfile.ZIP_DEFLATED, compresslevel=9) as apk:
        for dex in sorted((BUILD / 'dex').glob('*.dex')):
            apk.write(dex, dex.name)
        for assets_dir in assets:
            for file in assets_dir.rglob('*'):
                if file.is_file():
                    apk.write(file, 'assets/' + str(file.relative_to(assets_dir)))
        for jni_dir in native_libs:
            for file in jni_dir.rglob('*.so'):
                # 이미지 엔진은 전용 JNI(libcola_sd.so)로 교체했다. llmedge 네이티브는 넣지 않는다.
                if 'llmedge' in str(jni_dir):
                    continue
                # 144: RPC 서버 백엔드는 쓰지 않는다. APK 업로드 한도 때문에 제외.
                if file.name == 'libggml-rpc.so':
                    continue
                # 146: 145에서 변형을 armv9.2_2+armv8.0만 남긴 게 작은두뇌 1분26초의 원인.
                # ggml android_armv9.2_*는 SME 필수라 S25(SME 없음)에서 탈락하고
                # dotprod/i8mm 없는 armv8.0으로 떨어진다. S25 최적 armv9.0_1과
                # armv8.6_1을 복원하고, 대신 GPU(OpenCL) .so를 빼서 용량을 맞춘다.
                # GPU 시험은 CPU 속도 복원 확인 뒤 별도 토글로 다시 넣는다.
                if file.name in ('libggml-opencl.so', 'libOpenCL.so'):
                    continue
                if file.name.startswith('libggml-cpu-') and file.name not in (
                        'libggml-cpu-android_armv9.2_2.so', 'libggml-cpu-android_armv9.0_1.so',
                        'libggml-cpu-android_armv8.6_1.so', 'libggml-cpu-android_armv8.0_1.so'):
                    continue
                # 휴대폰(arm64) 전용으로 배포해 APK 용량을 줄인다.
                rel = str(file.relative_to(jni_dir))
                if rel.split('/')[0] != 'arm64-v8a':
                    continue
                # 네이티브 라이브러리는 원본 그대로 넣는다. strip은 v0.10.10에서
                # 도입된 뒤 실행 크래시가 보고돼 제거했다 (v0.10.9 방식 복원).
                apk.write(file, 'lib/' + str(file.relative_to(jni_dir)))

    aligned = BUILD / 'aligned.apk'
    run([BUILD_TOOLS / 'zipalign', '-f', '-P', '16', '4', unsigned, aligned])

    keystore = Path(os.environ.get('KEYSTORE_PATH') or (ROOT / 'debug.keystore'))
    if not keystore.exists():
        run([JAVA_HOME / 'bin/keytool', '-genkeypair', '-v', '-keystore', keystore,
             '-storepass', 'android', '-keypass', 'android', '-alias', 'androiddebugkey',
             '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
             '-dname', 'CN=Android Debug,O=Personal Agent,C=KR'])
    signed = ROOT / 'app/build/outputs/apk/debug/app-debug.apk'
    signed.parent.mkdir(parents=True, exist_ok=True)
    run([BUILD_TOOLS / 'apksigner', 'sign', '--ks', keystore,
         '--ks-pass', 'pass:' + os.environ.get('KEYSTORE_PASSWORD','android'), '--key-pass', 'pass:' + os.environ.get('KEY_PASSWORD', os.environ.get('KEYSTORE_PASSWORD','android')),
         '--out', signed, aligned])
    run([BUILD_TOOLS / 'apksigner', 'verify', '--verbose', signed])
    run([BUILD_TOOLS / 'aapt', 'dump', 'badging', signed])
    print('APK_READY', signed, signed.stat().st_size)

if __name__ == '__main__':
    main()
