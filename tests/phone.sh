#!/bin/bash
# Do the backups that go to the phone and come from there fit? Asks the Android app's own code:
#
#   tests/phone.sh <folder of the Android app: the master branch> <android.jar of the SDK>
#
# Needs a JDK. What Android has built in (android.net.Uri, org.json) is fetched from GitHub.
set -e; unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
APP=$(cd "$1" && pwd)/app/src/main/java/net/sourceforge/servestream; JAR=$(realpath "$2")
cd "$(dirname "$0")/.."; O=build/phone; H=tests/phone; rm -rf $O/out; mkdir -p $O/src/org/json $O/src/android/net $O/out
get() { [ -s "$2" ] || curl -sfL -o "$2" "https://raw.githubusercontent.com/$1"; }
for f in JSON JSONArray JSONException JSONObject JSONString JSONStringer JSONTokener; do
    get openjson/openjson/master/src/main/java/com/github/openjson/$f.java $O/src/org/json/$f.java
    sed -i 's/com\.github\.openjson/org.json/g' $O/src/org/json/$f.java
done
sed -i "/if (previousChar == '<') {/{N;N;s/.*/                    out.append('\\\\\\\\'); \/\/ as Android does/}" $O/src/org/json/JSONStringer.java
for f in Uri UriCodec; do get aosp-mirror/platform_frameworks_base/master/core/java/android/net/$f.java $O/src/android/net/$f.java; done
sed -i 's/readString8/readString/; s/writeString8/writeString/; s/getLegacyExternalStorageDirectory/getExternalStorageDirectory/; s/StrictMode\.on[A-Za-z]*(this, location);//; s/!Intent.isAccessUriMode(flags)/false/' $O/src/android/net/Uri.java
javac -nowarn -proc:none -d $O/out -cp "$JAR" $H/Phone.java $(find $H/stand $O/src -name '*.java') $APP/utils/{BackupUtils,Utils}.java $APP/bean/UriBean.java $APP/database/StreamDatabase.java $APP/transport/*.java 2>&1 | grep -A3 error && exit 1
g++ -std=c++17 -g -O1 -Wall -Wextra -fsanitize=address,undefined $H/backup.cpp src/app/json.cpp src/app/stations.cpp -o $O/backup
phone() { java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp $O/out:"$JAR" Phone "$@" 2>/dev/null; }

printf 'JPEG a picture\xff\xd8\x00\x01' > $O/picture
# name, address as it is typed, star, played, picture
printf '%s\t%s\t%s\t%s\t%s\n' \
    'SBS 파워FM' 'https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y' 1 1766800000 $O/picture \
    '라디오 서울' 'http://onair1.radioseoul1650.com:8000/radioseoul.mp3' 0 -1 '' \
    'MBC FM4U' 'https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=mfm' 0 1766800001 '' \
    '한글' 'http://a.example/한글 이름.mp3' 0 5 '' \
    '한글%' 'http://a.example/%ED%95%9C%EA%B8%80%20b.mp3?q=%2B&r=a+b' 1 6 '' \
    'pw' 'http://me:s3cret@a.example/x?y=1#z' 0 7 '' \
    'port' 'https://a.example:8443/' 0 8 '' \
    'mms' 'mms://media.example/live' 0 9 '' \
    'mmsh' 'mmsh://media.example:8080/live' 0 10 '' \
    'rtmp' 'rtmp://media.example/app/live' 0 11 '' \
    'rtsp' 'rtsp://media.example/live' 0 14 '' \
    'rtsp, port' 'rtsp://me:pw@media.example:8554/live?a=b#part' 0 15 '' \
    '"quoted" \ / <x>' 'http://q.example/a' 0 12 '' \
    'upper' 'http://UPPER.example/PATH' 0 13 '' > $O/typed.tsv
phone write $O/typed.tsv $O/phone.json
$O/backup $O/phone.json $O/ours.json $O/kept.json
phone read $O/phone.json > $O/phone.txt; phone read $O/ours.json > $O/ours.txt
[ "$(wc -l < $O/ours.txt)" = 14 ] && diff -a $O/phone.txt $O/ours.txt && echo "the phone reads our backup as it reads its own"
