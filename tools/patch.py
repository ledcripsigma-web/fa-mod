#!/usr/bin/env python3
# glue xapk splits into one apk, inject hook into smali, pack mod files, sign
import os, re, sys, glob, shutil, subprocess, json

W = "/tmp/work"
IN = "/tmp/in"
OUT = "/tmp/out"

def sh(c, check=True):
    r = subprocess.run(c, shell=True, capture_output=True, text=True)
    if check and r.returncode != 0:
        print(f"FAILED: {c}\n---stdout---\n{r.stdout[-4000:]}\n---stderr---\n{r.stderr[-4000:]}")
        sys.exit(1)
    return r.stdout

def main():
    os.makedirs(W, exist_ok=True)
    os.makedirs(OUT, exist_ok=True)
    os.chdir(W)

    if not os.path.exists("apkeditor.jar"):
        sh("curl -sL -o apkeditor.jar https://github.com/REAndroid/APKEditor/releases/download/V1.4.2/APKEditor-1.4.2.jar")
    if not os.path.exists("signer.jar"):
        sh("curl -sL -o signer.jar https://github.com/patrickfav/uber-apk-signer/releases/download/v1.3.0/uber-apk-signer-1.3.0.jar")

    xapk = glob.glob(f"{IN}/*.xapk")[0]
    print("xapk:", xapk, os.path.getsize(xapk))

    # 1 merge splits
    if not os.path.exists("merged.apk"):
        r=subprocess.run(f"java -jar apkeditor.jar m -i {xapk} -o merged.apk",shell=True,capture_output=True,text=True)
        if r.returncode!=0 or not os.path.exists("merged.apk"):
            print("merge from xapk failed, unzipping and merging dir")
            shutil.rmtree("xdir",ignore_errors=True)
            os.makedirs("xdir")
            sh(f"unzip -q {xapk} -d xdir")
            sh("java -jar apkeditor.jar m -i xdir -o merged.apk")
    print("merged:", os.path.getsize("merged.apk"))

    # 2 decode to smali
    if not os.path.exists("dec"):
        sh("java -jar apkeditor.jar d -i merged.apk -o dec")
    ups = glob.glob("dec/**/UnityPlayer.smali", recursive=True)
    assert ups, "UnityPlayer.smali not found"
    up = ups[0]
    src = open(up).read()
    if "Lcom/fa/mod/Hook;->init" not in src:
        m = re.search(r"(\.method public constructor <init>\(Landroid/content/Context;[^)]*\)V)(.*?)(\.end method)", src, re.S)
        assert m, "UnityPlayer ctor not found"
        body = m.group(2)
        inject = "\n    invoke-static {p1}, Lcom/fa/mod/Hook;->init(Landroid/content/Context;)V\n"
        # put after the super call, else right before last return-void
        idx = body.rfind("return-void")
        assert idx >= 0, "ctor return not found"
        body2 = body[:idx] + inject + body[idx:]
        src = src[:m.start(2)] + body2 + src[m.end(2):]
        open(up, "w").write(src)
        print("hook injected")
    else:
        print("hook present")

    # 3 build patched apk
    if os.path.exists("built.apk"):
        os.remove("built.apk")
    sh("java -jar apkeditor.jar b -i dec -o built.apk")
    print("built:", os.path.getsize("built.apk"))

    # 4 drop old signatures, add classes2.dex + libfa.so
    sh("zip -qd built.apk 'META-INF/*' || true", check=False)
    names=set(subprocess.run("unzip -l built.apk",shell=True,capture_output=True,text=True).stdout.split())
    idx=2
    while f"classes{idx}.dex" in names: idx+=1
    dexname=f"classes{idx}.dex"
    add = f"{W}/addon"
    shutil.rmtree(add, ignore_errors=True)
    os.makedirs(f"{add}/modlib")
    shutil.copy(f"{IN}/classes2.dex", f"{add}/{dexname}")
    shutil.copy(f"{IN}/libfa.so", f"{add}/modlib/libfa.so")
    sh(f"cd {add} && zip -q -r {W}/built.apk {dexname} modlib")
    print("packed", dexname)

    # 5 align + sign
    bt = os.environ.get("ANDROID_BT", "").strip()
    zipalign = f"{bt}/zipalign" if bt else "zipalign"
    if not os.path.exists(zipalign):
        zipalign = "zipalign"
    sh(f"{zipalign} -f 4 built.apk aligned.apk")
    ks = f"{os.path.expanduser('~')}/.fa_keystore.jks"
    if not os.path.exists(ks):
        sh(f"keytool -genkeypair -keystore {ks} -alias fa -keyalg RSA -keysize 2048 "
           f"-validity 10000 -storepass famod123 -keypass famod123 -dname CN=famod")
    apksigner = f"{bt}/apksigner" if bt else "apksigner"
    if not os.path.exists(apksigner):
        apksigner = "apksigner"
    final = f"{OUT}/fa-mod.apk"
    if os.path.exists(final):
        os.remove(final)
    sh(f"{apksigner} sign --ks {ks} --ks-pass pass:famod123 --key-pass pass:famod123 "
       f"--out {final} aligned.apk")
    print("FINAL", final, os.path.getsize(final))
    json.dump({"version": os.environ.get("GAME_VER", "unknown")}, open(f"{OUT}/meta.json", "w"))

if __name__ == "__main__":
    main()
