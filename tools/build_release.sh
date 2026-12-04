#!/bin/sh
# Builds the signed Google Play bundle (app-release.aab) in one step.
# Run from the repository root on the machine that already compiles the app (Android Studio / SDK installed):
#     sh tools/build_release.sh
# First run: creates the upload keystore (android/upload.jks) and the production risk-list key
# (secure/guardfraud247-list-private.pem). KEEP BOTH SAFE AND PRIVATE; back them up offline.
set -e
cd "$(dirname "$0")/.."

mkdir -p secure
LIST_KEY=secure/guardfraud247-list-private.pem
if [ ! -f "$LIST_KEY" ]; then
  echo "== Creating the production risk-list signing key (one time)"
  python3 tools/risklist_tool.py keygen "$LIST_KEY"
fi
PUB=$(python3 tools/risklist_tool.py pubkey "$LIST_KEY")

echo "== Signing the shipped risk list with the production key"
python3 tools/risklist_tool.py sign "$LIST_KEY" web/risklist/risklist.json
cp web/risklist/risklist.json web/risklist/risklist.json.sig android/app/src/main/assets/

if [ ! -f android/keystore.properties ]; then
  echo "== Creating the Play upload key (one time). Choose a strong password and write it down."
  keytool -genkeypair -v -keystore android/upload.jks -alias guardfraud247 -keyalg RSA -keysize 4096 -validity 9125 \
    -dname "CN=Guard Eye, O=Newsoft International Ltd, L=Borehamwood, C=GB"
  printf 'Keystore password used above: '; read -r PW
  cat > android/keystore.properties <<EOP
storeFile=upload.jks
storePassword=$PW
keyAlias=guardfraud247
keyPassword=$PW
EOP
  chmod 600 android/keystore.properties
fi

echo "== Building the signed bundle"
cd android
./gradlew :app:bundleRelease -PguardeyeListKey="$PUB"
echo
echo "Bundle ready: android/app/build/outputs/bundle/release/app-release.aab"
echo "Upload it in Play Console > Testing > Internal testing first."
echo "Risk-list public key (keep with the hosting notes): $PUB"
