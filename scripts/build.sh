#!/bin/bash
# Copyright 2026 yzzdiao (Gatsbyzz) — Apache License 2.0
#
# 从零构建迷你解压器 APK（不需要 Android Studio / Gradle / 完整 Android SDK）
# 前置依赖：JDK 17、aapt (Debian/Ubuntu: apt install aapt)、python3、curl 或 node
# 用法：bash scripts/build.sh
set -e
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
TOOLS="$ROOT/.tools"
BUILD="$ROOT/.build"
JAVA_BIN="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-arm64}/bin"

mkdir -p "$TOOLS" "$BUILD"

echo "=== [1/7] 下载第三方依赖 jar ==="
dl() {
  local out="$1" url="$2"
  if [ -s "$TOOLS/$out" ]; then echo "  已有 $out"; return; fi
  echo "  下载 $out"
  if command -v curl >/dev/null 2>&1; then
    curl -fSL --retry 2 -o "$TOOLS/$out" "$url"
  else
    node -e '
      const https=require("https"),fs=require("fs");
      const [u,o]=process.argv.slice(1);
      https.get(u,{timeout:60000},res=>{
        if(res.statusCode>=300&&res.statusCode<400&&res.headers.location)
          return https.get(res.headers.location,r=>r.pipe(fs.createWriteStream(o))).on("error",e=>{console.error(e);process.exit(1)});
        if(res.statusCode!==200){console.error("HTTP",res.statusCode);process.exit(1)}
        res.pipe(fs.createWriteStream(o));
      }).on("error",e=>{console.error(e);process.exit(1)});
    ' "$url" "$TOOLS/$out"
  fi
}

G="https://maven.aliyun.com/repository/public"
dl android.jar        "$G/com/google/android/android/4.1.1.4/android-4.1.1.4.jar"
dl commons-compress.jar "$G/org/apache/commons/commons-compress/1.28.0/commons-compress-1.28.0.jar"
dl xz.jar             "$G/org/tukaani/xz/1.10/xz-1.10.jar"
dl junrar.jar         "$G/com/github/junrar/junrar/7.5.10/junrar-7.5.10.jar"
dl commons-io.jar     "$G/commons-io/commons-io/2.16.0/commons-io-2.16.0.jar"
dl commons-lang3.jar  "$G/org/apache/commons/commons-lang3/3.14.0/commons-lang3-3.14.0.jar"
dl commons-codec.jar  "$G/commons-codec/commons-codec/1.16.0/commons-codec-1.16.0.jar"
dl commons-logging.jar "$G/commons-logging/commons-logging/1.2/commons-logging-1.2.jar"
dl r8.jar             "https://maven.aliyun.com/repository/google/com/android/tools/r8/8.13.25/r8-8.13.25.jar"

echo "=== [2/7] 构造 aapt 用的 framework.jar ==="
python3 - "$TOOLS" <<'PY'
import sys, zipfile, os
tools = sys.argv[1]
arsc = zipfile.ZipFile(os.path.join(tools, 'android.jar')).read('resources.arsc')
fw_manifest = open('bootstrap/framework/AndroidManifest.xml', 'rb').read()
with zipfile.ZipFile(os.path.join(tools, 'framework.jar'), 'w') as o:
    o.writestr('resources.arsc', arsc, compress_type=zipfile.ZIP_STORED)
    o.writestr('AndroidManifest.xml', fw_manifest, compress_type=zipfile.ZIP_STORED)
# 最小核心库，供 d8 解析 java.lang.Object 父类
os.makedirs(os.path.join(tools, 'corelib/java/lang'), exist_ok=True)
jmod = None
for root in [os.environ.get('JAVA_HOME',''), '/usr/lib/jvm/java-17-openjdk-arm64']:
    p = os.path.join(root, 'jmods/java.base.jmod')
    if os.path.exists(p): jmod = p; break
if jmod:
    obj = zipfile.ZipFile(jmod).read('classes/java/lang/Object.class')
    open(os.path.join(tools, 'corelib/java/lang/Object.class'), 'wb').write(obj)
    with zipfile.ZipFile(os.path.join(tools, 'corelib.jar'), 'w') as o:
        o.writestr('java/lang/Object.class', obj, compress_type=zipfile.ZIP_STORED)
PY

echo "=== [3/7] aapt 编译二进制 AndroidManifest.xml + resources.arsc ==="
aapt package -f -M app/AndroidManifest.xml -I "$TOOLS/framework.jar" \
  -F "$BUILD/resources.apk" -S app/res

echo "=== [4/7] javac 编译 Java 源码 ==="
rm -rf "$BUILD/classes" && mkdir -p "$BUILD/classes"
CP="$TOOLS/android.jar:$TOOLS/commons-compress.jar:$TOOLS/xz.jar:$TOOLS/junrar.jar:$TOOLS/commons-io.jar:$TOOLS/commons-lang3.jar:$TOOLS/commons-codec.jar:$TOOLS/commons-logging.jar"
javac -source 8 -target 8 -cp "$CP" -d "$BUILD/classes" \
  src/com/dsh/unzip/MainActivity.java 2>&1 | grep -v "bootstrap class path\|source value 8\|target value 8\|deprecated" || true
test -f "$BUILD/classes/com/dsh/unzip/MainActivity.class" || { echo "编译失败"; exit 1; }

echo "=== [5/7] 解包依赖 class 并用 d8 生成 classes.dex ==="
cd "$BUILD/classes"
for j in commons-compress xz junrar commons-io commons-logging commons-lang3 commons-codec; do
  "$JAVA_BIN/jar" xf "$TOOLS/$j.jar"
done
rm -rf META-INF
cd "$ROOT"
rm -rf "$BUILD/dexout" && mkdir -p "$BUILD/dexout"
find "$BUILD/classes" -name '*.class' > "$BUILD/classes.list"
java -cp "$TOOLS/r8.jar" com.android.tools.r8.D8 \
  --lib "$TOOLS/android.jar" --lib "$TOOLS/corelib.jar" \
  --min-api 21 --output "$BUILD/dexout" @"$BUILD/classes.list"

echo "=== [6/7] 组装 APK（resources.arsc / xml / png 不压缩）==="
python3 - "$BUILD" <<'PY'
import sys, zipfile, os
b = sys.argv[1]
out = os.path.join(b, 'unsigned.apk')
with zipfile.ZipFile(out, 'w') as z:
    z.write(os.path.join(b, 'dexout/classes.dex'), 'classes.dex',
            compress_type=zipfile.ZIP_DEFLATED)
    zz = zipfile.ZipFile(os.path.join(b, 'resources.apk'))
    for n in zz.namelist():
        data = zz.read(n)
        ct = zipfile.ZIP_STORED if (n == 'resources.arsc' or n.endswith('.xml') or n.endswith('.png')) else zipfile.ZIP_DEFLATED
        z.writestr(n, data, compress_type=ct)
PY

echo "=== [7/7] 签名并验证 ==="
if [ ! -f "$BUILD/debug.keystore" ]; then
  "$JAVA_BIN/keytool" -genkeypair -validity 10000 \
    -keystore "$BUILD/debug.keystore" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 \
    -dname "CN=MiniUnzip, OU=Personal, O=Personal, L=NA, ST=NA, C=CN" >/dev/null 2>&1
fi
"$JAVA_BIN/jarsigner" -keystore "$BUILD/debug.keystore" -storepass android \
  -keypass android -signedjar "$BUILD/mini-unzip.apk" "$BUILD/unsigned.apk" \
  androiddebugkey 2>&1 | grep -v "self-signed\|POSIX" || true
aapt dump badging "$BUILD/mini-unzip.apk" | head -8
echo "完成：$BUILD/mini-unzip.apk"
