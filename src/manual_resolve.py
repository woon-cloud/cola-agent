#!/usr/bin/env python3
import os, re, subprocess, sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent
DEPS = ROOT / 'manual-deps'
DEPS.mkdir(exist_ok=True)
REPOS = [
    'https://dl.google.com/dl/android/maven2',
    'https://repo.maven.apache.org/maven2',
    'https://plugins.gradle.org/m2',
    'https://central.sonatype.com/repository/maven-snapshots',
]
NS = {'m': 'http://maven.apache.org/POM/4.0.0'}

def artifact_path(group, artifact, version, filename):
    return f"{group.replace('.', '/')}/{artifact}/{version}/{filename}"

def download(group, artifact, version, ext):
    # 184: Sonatype 스냅샷은 타임스탬프 파일명이라 고정 빌드를 직접 가리킨다.
    if version.endswith('-SNAPSHOT') or version.startswith('6.1.0-2026'):
        filename = f"{artifact}-{version}.{ext}"
        out = DEPS / filename
        if out.exists() and out.stat().st_size > 0:
            return out
        fixed = version if version.startswith('6.1.0-2026') else '6.1.0-20261115.100815-3'
        url = (f"https://central.sonatype.com/repository/maven-snapshots/"
               f"{group.replace('.', '/')}/{artifact}/6.1.0-SNAPSHOT/{artifact}-{fixed}.{ext}")
        result = subprocess.run(['curl', '-L', '--fail', '-sS', '-o', str(out), url])
        if result.returncode == 0 and out.exists() and out.stat().st_size > 0:
            return out
        if out.exists():
            out.unlink()
        return None
    filename = f"{artifact}-{version}.{ext}"
    out = DEPS / filename
    if out.exists() and out.stat().st_size > 0:
        return out
    for repo in REPOS:
        url = f"{repo}/{artifact_path(group, artifact, version, filename)}"
        result = subprocess.run(['curl', '-L', '--fail', '-sS', '-o', str(out), url])
        if result.returncode == 0 and out.exists() and out.stat().st_size > 0:
            return out
    if out.exists():
        out.unlink()
    return None

def text(elem, path):
    found = elem.find(path, NS)
    return found.text.strip() if found is not None and found.text else None

def parse_pom(path):
    root = ET.parse(path).getroot()
    props = {}
    props_elem = root.find('m:properties', NS)
    if props_elem is not None:
        for child in props_elem:
            tag = child.tag.split('}')[-1]
            props[tag] = child.text or ''
    # dependencyManagement versions
    managed = {}
    for dep in root.findall('.//m:dependencyManagement/m:dependencies/m:dependency', NS):
        g, a, v = text(dep,'m:groupId'), text(dep,'m:artifactId'), text(dep,'m:version')
        if g and a and v:
            managed[(g,a)] = resolve(v, props)
    deps = []
    deps_elem = root.find('m:dependencies', NS)
    if deps_elem is None:
        return deps
    for dep in deps_elem.findall('m:dependency', NS):
        g, a = text(dep,'m:groupId'), text(dep,'m:artifactId')
        v = text(dep,'m:version')
        if v:
            v = resolve(v, props)
        elif (g,a) in managed:
            v = managed[(g,a)]
        scope = text(dep,'m:scope') or 'compile'
        typ = text(dep,'m:type') or 'jar'
        optional = text(dep,'m:optional') == 'true'
        if g and a and v and scope in ('compile','runtime') and not optional:
            deps.append((resolve(g,props), resolve(a,props), v, typ))
    return deps

def resolve(value, props):
    if not value:
        return value
    value = value.strip().strip('[]')
    def repl(match):
        return props.get(match.group(1), match.group(0))
    return re.sub(r'\$\{([^}]+)\}', repl, value)

initial = [
    ('androidx.core','core','1.16.0','aar'),
    ('com.google.guava','guava','33.4.8-android','jar'),
    ('com.google.mlkit','genai-prompt','1.0.0','aar'),
    ('net.ladenthin','llama-android','6.1.0-20261115.100815-3','aar'),  # 185 스냅샷 고유빌드 고정 b12408
    ('com.google.ai.edge.litert','litert','1.4.2','aar'),
    ('com.google.ai.edge.litert','litert-api','1.4.2','aar'),
    ('com.fasterxml.jackson.core','jackson-databind','2.18.2','jar'),
    ('com.fasterxml.jackson.core','jackson-core','2.18.2','jar'),
    ('com.fasterxml.jackson.core','jackson-annotations','2.18.2','jar'),
    ('org.jetbrains.kotlin','kotlin-stdlib','2.0.0','jar'),
    ('org.jetbrains.kotlinx','kotlinx-coroutines-core-jvm','1.10.1','jar'),
]
queue = list(initial)
seen = {}
files = []
while queue:
    group, artifact, version, typ = queue.pop(0)
    key = (group, artifact)
    if key in seen:
        continue
    # Skip empty listenablefuture placeholder; guava contains it, ML Kit needs real one handled below.
    if artifact == 'listenablefuture' and version.startswith('9999'):
        continue
    seen[key] = version
    pom = download(group, artifact, version, 'pom')
    if pom is None:
        print(f'WARN no pom {group}:{artifact}:{version}', file=sys.stderr)
        continue
    ext = 'aar' if typ == 'aar' else 'jar'
    binary = download(group, artifact, version, ext)
    if binary is None and ext == 'jar':
        binary = download(group, artifact, version, 'aar')
    if binary is None:
        print(f'WARN no binary {group}:{artifact}:{version}:{typ}', file=sys.stderr)
    else:
        files.append(binary)
        print(f'{group}:{artifact}:{version} -> {binary.name}')
    try:
        for dep in parse_pom(pom):
            # llmedge: 이미지 엔진만 쓰므로 무거운 전이 의존성은 제외하고 Kotlin 런타임만 가져온다.
            if artifact == 'llmedge' and dep[1] not in ('kotlin-stdlib','kotlinx-coroutines-core','kotlinx-coroutines-core-jvm'):
                continue
            if (dep[0], dep[1]) not in seen:
                queue.append(dep)
    except Exception as e:
        print(f'WARN pom parse {pom}: {e}', file=sys.stderr)

# Ensure real listenablefuture for ML Kit
if not any(f.name.startswith('listenablefuture-1.0') for f in files):
    f = download('com.google.guava','listenablefuture','1.0','jar')
    if f: files.append(f)

(ROOT / 'manual-deps.txt').write_text('\n'.join(str(f) for f in files) + '\n')
print(f'Total {len(files)} artifacts')
