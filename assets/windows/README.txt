ServeStream 윈도우 시험판 @VERSION@

소리를 시험하는 첫 번째 판입니다. 녹음과 방송국 편집은 아직 없습니다.


켜는 법

1. 압축 파일을 먼저 풉니다. 압축 파일 안에서 바로 누르면 켜지지 않습니다.
2. 64비트 윈도우에서는 64bit 폴더, 32비트 윈도우에서는 32bit 폴더의 ServeStream.exe를 켭니다.
   모르겠으면 32bit를 켜 보세요. 32비트용은 두 윈도우에서 모두 켜집니다.
3. "Windows의 PC 보호" 창이 나오면 "추가 정보"를 누르고 "실행"을 누릅니다.
   서명이 없는 프로그램이라서 나오는 창입니다.

윈도우 11에서 "스마트 앱 컨트롤"이 막았다고 나오면 그 PC에서는 아직 켤 수 없습니다.
이것도 서명이 없어서이고, 프로그램 하나만 풀어 주는 방법은 없습니다.

윈도우 7은 서비스 팩 1이 있어야 합니다. 따로 설치할 것은 없습니다.


쓰는 법

목록에서 방송국을 누르면 재생됩니다. 맨 위 칸에 방송 주소를 넣고 Enter를 누르면 목록에 들어갑니다.
LIVE 왼쪽의 막대를 끌면 지나간 방송을 최대 30분까지 되돌려 듣습니다. LIVE를 누르면 지금 방송으로 돌아옵니다.

Space             재생, 일시정지
↑ ↓               앞 방송국, 다음 방송국
← →               10초 뒤로, 10초 앞으로
End               지금 방송으로
Ctrl + ↑ ↓        소리 크기
Ctrl + V          복사한 주소 넣기


확인해 주시면 좋은 것

- 방송국 일곱 곳이 모두 소리가 나는지
- 인터넷을 잠깐 끊었다가 이으면 저절로 이어지는지
- 이어폰을 꽂거나 빼도 소리가 이어지는지
- PC를 절전했다가 깨우면 이어지는지
- 글자나 그림이 깨지거나 잘린 곳이 있는지


이상할 때

왼쪽 아래의 "기록 보기"를 누르면 메모장이 열립니다. 그 내용을 저장해서 보내 주세요.
창이 열리지 않으면 %LOCALAPPDATA%\ServeStream 폴더의 ServeStream.log를 보내 주세요.
방송 주소는 서버 이름까지만 기록하고, 뒷부분은 남기지 않습니다.


지우는 법

이 폴더를 지우면 됩니다. 설정까지 지우려면 %APPDATA%\ServeStream과 %LOCALAPPDATA%\ServeStream 폴더도 지웁니다.


같이 들어 있는 것

ServeStream       Apache License 2.0
                  https://github.com/whyzner/ServeStreamReborn/tree/windows
FFmpeg 7.1.5      LGPL 3. av로 시작하는 DLL 세 개와 swresample-5.dll
                  소스와 우리가 고친 곳, 빌드하는 법은 위 주소의 third_party 폴더에 있습니다.
OpenSSL 3.5.10    Apache License 2.0. avformat-61.dll 안에 있습니다.
Noto Sans KR      SIL Open Font License 1.1
cacert.pem        모질라의 인증서 목록, MPL 2.0 (https://www.mozilla.org/MPL/2.0/)
mingw-w64         프로그램에 들어 있는 실행 라이브러리

라이선스 전문은 licenses 폴더에 있습니다.
