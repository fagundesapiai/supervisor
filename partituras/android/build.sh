#!/bin/bash
# Gera o APK. Requer: apt install aapt apksigner zipalign dalvik-exchange libandroid-23-java (e um JDK)
# Uso: CHAVE=/caminho/chave.jks SENHA=... ./build.sh saida.apk
# Use sempre a mesma chave: sem ela, o Android recusa a atualização e é preciso desinstalar.
set -euo pipefail
saida=$(realpath -m "$1"); cd "$(dirname "$0")"
: "${CHAVE:?}" "${SENHA:?}"; export SENHA
sdk=$(find /usr/lib/android-sdk/platforms/android-23 /usr/share/java -name 'android.jar' -o -name 'com.android.android-23*.jar' 2>/dev/null | head -1)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
mkdir "$t/assets" "$t/classes"
cp ../index.html ../pdf.min.js ../pdf.worker.min.js ../pdfjs-LICENSE.txt "$t/assets/"
javac -nowarn -source 8 -target 8 -bootclasspath "$sdk" -d "$t/classes" $(find src -name '*.java')
dalvik-exchange --dex --min-sdk-version=24 --output="$t/classes.dex" "$t/classes"
aapt package -f -M AndroidManifest.xml -S res -A "$t/assets" -I "$sdk" -0 arsc -F "$t/a.apk"
(cd "$t" && aapt add a.apk classes.dex >/dev/null)
zipalign -f -p 4 "$t/a.apk" "$t/b.apk"
apksigner sign --ks "$CHAVE" --ks-pass env:SENHA --out "$saida" "$t/b.apk"
