#!/usr/bin/env python3
"""ML Kit 依赖获取与打包布局。

mldeps.py fetch  —— 从 Google Maven / Maven Central 递归拉 AAR/JAR 到 third_party/m2，并解包到 third_party/x
mldeps.py layout <workdir> —— 每个 artifact 取最高版本，产出：
    <workdir>/deps/classpath.txt   javac / d8 用的 jar 列表（每行一个）
    <workdir>/deps/assets/         合并后的 assets（ML Kit 模型）
    <workdir>/deps/lib/<abi>/      .so
"""
import os
import re
import shutil
import subprocess
import sys
import urllib.request
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
THIRD = os.path.join(ROOT, "third_party")
M2 = os.path.join(THIRD, "m2")
X = os.path.join(THIRD, "x")

ROOTS = [("com.google.mlkit", "text-recognition-chinese", "16.0.1")]
MIRRORS = [
    "https://dl.google.com/dl/android/maven2",
    "https://repo1.maven.org/maven2",
]
NS = "{http://maven.apache.org/POM/4.0.0}"
# 默认两个 ABI，行为与之前一致；想瘦身可 KCB_ABIS=arm64-v8a
ABIS = [a.strip() for a in os.environ.get("KCB_ABIS", "arm64-v8a,armeabi-v7a").split(",") if a.strip()]


def fetch(url, dest):
    req = urllib.request.Request(url, headers={"User-Agent": "kcb-build/1.0"})
    with urllib.request.urlopen(req, timeout=120) as r:
        data = r.read()
    with open(dest, "wb") as f:
        f.write(data)
    return len(data)


def vkey(v):
    return [int(x) if x.isdigit() else 0 for x in re.split(r"[.\-+]", v) if x]


def cmd_fetch():
    resolved = {}
    queue = list(ROOTS)
    seen = set()
    while queue:
        g, a, v = queue.pop(0)
        if (g, a, v) in seen:
            continue
        seen.add((g, a, v))
        base = os.path.join(M2, g.replace(".", "/"), a, v)
        os.makedirs(base, exist_ok=True)
        pom = os.path.join(base, "%s-%s.pom" % (a, v))
        ok = False
        for m in MIRRORS:
            try:
                fetch("%s/%s/%s/%s/%s-%s.pom" % (m, g.replace(".", "/"), a, v, a, v), pom)
                ok = True
                break
            except Exception:
                continue
        if not ok:
            print("  POM 缺失 %s:%s:%s（跳过）" % (g, a, v))
            continue
        try:
            root = ET.parse(pom).getroot()
        except Exception:
            continue
        pack = (root.findtext(NS + "packaging") or "jar").strip()
        if pack in ("aar", "jar"):
            dest = os.path.join(base, "%s-%s.%s" % (a, v, pack))
            if not os.path.exists(dest):
                for m in MIRRORS:
                    try:
                        n = fetch("%s/%s/%s/%s/%s-%s.%s" % (m, g.replace(".", "/"), a, v, a, v, pack), dest)
                        print("  + %s:%s:%s %s %dKB" % (g, a, v, pack, n // 1024))
                        break
                    except Exception:
                        continue
        deps = root.find(NS + "dependencies")
        if deps is None:
            continue
        for d in deps.findall(NS + "dependency"):
            dg = (d.findtext(NS + "groupId") or "").strip()
            da = (d.findtext(NS + "artifactId") or "").strip()
            dv = (d.findtext(NS + "version") or "").strip()
            scope = (d.findtext(NS + "scope") or "compile").strip()
            opt = (d.findtext(NS + "optional") or "false").strip()
            if not dg or not da or not dv or "${" in dv:
                continue
            if opt == "true" or scope in ("test", "provided", "system"):
                continue
            prev = resolved.get((dg, da))
            if prev and vkey(prev) >= vkey(dv):
                continue
            resolved[(dg, da)] = dv
            queue.append((dg, da, dv))

    # 解包
    if os.path.isdir(X):
        shutil.rmtree(X)
    os.makedirs(X, exist_ok=True)
    for dirpath, _, files in os.walk(M2):
        for fn in files:
            if not fn.endswith((".aar", ".jar")):
                continue
            stem = fn.rsplit(".", 1)[0]
            target = os.path.join(X, stem)
            os.makedirs(target, exist_ok=True)
            if fn.endswith(".aar"):
                subprocess.check_call(["unzip", "-qo", os.path.join(dirpath, fn), "-d", target])
            else:
                shutil.copy(os.path.join(dirpath, fn), os.path.join(target, fn))
    print("依赖就绪：%s" % X)


def cmd_layout(work):
    deps = os.path.join(work, "deps")
    shutil.rmtree(deps, ignore_errors=True)
    os.makedirs(os.path.join(deps, "assets"), exist_ok=True)

    # artifact -> 最高版本目录
    best = {}
    for name in sorted(os.listdir(X)):
        d = os.path.join(X, name)
        if not os.path.isdir(d):
            continue
        m = re.match(r"^(.*)-(\d[^-]*(?:-[\w.]+)*)$", name)
        if not m:
            continue
        art, ver = m.group(1), m.group(2)
        if art not in best or vkey(ver) > vkey(best[art][0]):
            best[art] = (ver, d)

    jars, counts = [], 0
    for art, (ver, d) in sorted(best.items()):
        cj = os.path.join(d, "classes.jar")
        if os.path.exists(cj):
            jars.append(cj)
        else:
            for fn in os.listdir(d):
                if fn.endswith(".jar"):
                    jars.append(os.path.join(d, fn))
                    break
        # assets 合并
        a = os.path.join(d, "assets")
        if os.path.isdir(a):
            for dirpath, _, files in os.walk(a):
                rel = os.path.relpath(dirpath, a)
                out = os.path.join(deps, "assets", rel) if rel != "." else os.path.join(deps, "assets")
                os.makedirs(out, exist_ok=True)
                for fn in files:
                    shutil.copy(os.path.join(dirpath, fn), os.path.join(out, fn))
                    counts += 1
        # so 合并
        jn = os.path.join(d, "jni")
        if os.path.isdir(jn):
            for abi in ABIS:
                src = os.path.join(jn, abi)
                if not os.path.isdir(src):
                    continue
                dst = os.path.join(deps, "lib", abi)
                os.makedirs(dst, exist_ok=True)
                for fn in os.listdir(src):
                    shutil.copy(os.path.join(src, fn), os.path.join(dst, fn))

    with open(os.path.join(deps, "classpath.txt"), "w") as f:
        f.write("\n".join(jars) + "\n")
    print("jar %d 个，assets %d 个文件" % (len(jars), counts))
    for abi in ABIS:
        p = os.path.join(deps, "lib", abi)
        if os.path.isdir(p):
            print("  %s: %s" % (abi, ", ".join(sorted(os.listdir(p)))))


if __name__ == "__main__":
    if len(sys.argv) < 2 or sys.argv[1] not in ("fetch", "layout"):
        print(__doc__)
        sys.exit(1)
    if sys.argv[1] == "fetch":
        cmd_fetch()
    else:
        cmd_layout(sys.argv[2])
