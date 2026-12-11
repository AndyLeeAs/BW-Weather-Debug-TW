#!/bin/sh
# 自己做的 TLS 1.2 (GCM) 的電腦端測試，不需要 Android。用法：sh tools/tls-test.sh
set -e
cd "$(dirname "$0")/.."
T=$(mktemp -d)
P=testpass
keytool -genkeypair -alias rsa -keyalg RSA -keysize 2048 -dname CN=localhost -ext SAN=dns:localhost \
    -validity 2 -storetype PKCS12 -keystore "$T/rsa.p12" -storepass $P -keypass $P >/dev/null 2>&1
keytool -genkeypair -alias ec -keyalg EC -groupname secp256r1 -dname CN=localhost -ext SAN=dns:localhost \
    -validity 2 -storetype PKCS12 -keystore "$T/ec.p12" -storepass $P -keypass $P >/dev/null 2>&1
keytool -genkeypair -alias ec384 -keyalg EC -groupname secp384r1 -dname CN=localhost -ext SAN=dns:localhost \
    -validity 2 -storetype PKCS12 -keystore "$T/ec384.p12" -storepass $P -keypass $P >/dev/null 2>&1
keytool -genkeypair -alias wrong -keyalg RSA -keysize 2048 -dname CN=wrong.test -ext SAN=dns:wrong.test \
    -validity 2 -storetype PKCS12 -keystore "$T/wrong.p12" -storepass $P -keypass $P >/dev/null 2>&1
W=weather/src/main/java/io/github/andyleeas/wx
javac -encoding UTF-8 -nowarn -d "$T/out" $W/Gcm.java $W/Tls.java tools/TlsTest.java
R="java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp $T/out"
echo "### RSA, P-256";  $R -Djdk.tls.namedGroups=secp256r1 io.github.andyleeas.wx.TlsTest "$T/rsa.p12" $P rsa "$T/wrong.p12"
echo "### RSA, P-384";  $R -Djdk.tls.namedGroups=secp384r1 io.github.andyleeas.wx.TlsTest "$T/rsa.p12" $P rsa "$T/wrong.p12"
echo "### EC P-256";    $R io.github.andyleeas.wx.TlsTest "$T/ec.p12" $P ec "$T/wrong.p12"
echo "### EC P-384";    $R -Djdk.tls.namedGroups=secp384r1 io.github.andyleeas.wx.TlsTest "$T/ec384.p12" $P ec384 "$T/wrong.p12"
rm -rf "$T"
echo "### 雷達格點解析 (RadarGridTest)"
T2=$(mktemp -d)
javac -encoding UTF-8 -nowarn -d "$T2" weather/src/main/java/io/github/andyleeas/wx/Grid.java tools/RadarGridTest.java
java -Dfile.encoding=UTF-8 -cp "$T2" io.github.andyleeas.wx.RadarGridTest
rm -rf "$T2"
