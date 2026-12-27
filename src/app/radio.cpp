#include "radio.h"

#include "../engine/address.h"
#include "../engine/output.h"

/* For the test window. From stage 2 on the list comes from the listener, or from his phone. */
static const Station KNOWN[] = {
    { "SBS 파워FM", "https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y" },
    { "SBS 러브FM", "https://apis.sbs.co.kr/play-api/1.0/livestream/lovepc/lovefm?protocol=hls&ssl=Y" },
    { "MBC FM4U", "https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=mfm" },
    { "KBS 클래식FM", "https://cfpwwwapi.kbs.co.kr/api/v1/landing/live/channel_code/24" },
    { "EBS FM", "https://ebsonair.ebs.co.kr/fmradiofamilypc/familypc1m/playlist.m3u8" },
    { "CBS 표준FM", "https://m-aac.cbs.co.kr/mweb_cbs981/_definst_/cbs981.stream/playlist.m3u8" },
    { "라디오 서울", "http://onair1.radioseoul1650.com:8000/radioseoul.mp3" },
};

/* As on the phone: half an hour, and a PC has the memory for it. */
static const int64_t KEEP = 30 * 60 * 1000000LL, KEEP_BYTES = 80 << 20;

Radio::Radio(std::function<void()> changed) : player_(ss::make_wasapi_output()), stations_(std::begin(KNOWN), std::end(KNOWN))
{
    player_.set_time_shift(KEEP, KEEP_BYTES);
    player_.on_change(std::move(changed));
}

Radio::~Radio() { player_.on_change(nullptr); }

static std::string host(const std::string &address)
{
    size_t from = address.find("://");
    from = from == std::string::npos ? 0 : from + 3;
    std::string h = address.substr(from, address.find_first_of("/?#", from) - from);
    const size_t at = h.rfind('@');
    return at == std::string::npos ? h : h.substr(at + 1);
}

int Radio::add(const std::string &address, const std::string &name)
{
    for (size_t i = 0; i < stations_.size(); i++) {
        if (stations_[i].address == address) {
            return (int) i;
        }
    }
    stations_.push_back({ name.empty() ? host(address) : name, address, true });
    return (int) stations_.size() - 1;
}

void Radio::remove(int i)
{
    if (i < 0 || i >= (int) stations_.size() || !stations_[i].own) {
        return;
    }
    if (i == chosen_) {
        stop();
    }
    stations_.erase(stations_.begin() + i);
    if (chosen_ > i || chosen_ >= (int) stations_.size()) {
        chosen_--;
    }
}

void Radio::choose(int i)
{
    if (i >= 0 && i < (int) stations_.size()) {
        chosen_ = i;
    }
}

void Radio::play(int i)
{
    if (i >= 0 && i < (int) stations_.size()) {
        chosen_ = i;
        player_.play(stations_[i].address);
    }
}

void Radio::step(int by)
{
    const int n = (int) stations_.size();
    if (n) {
        play(((chosen_ + by) % n + n) % n);
    }
}

void Radio::press()
{
    const ss::Status s = status();
    if (s.phase == ss::Phase::Stopped) {
        play(chosen_);
    } else if (s.phase == ss::Phase::Paused || s.phase == ss::Phase::Ended || s.phase == ss::Phase::Failed) {
        player_.resume();
    } else if (s.phase == ss::Phase::Connecting) {
        player_.stop(); /* there is nothing to go on with yet */
    } else {
        player_.pause();
    }
}

void Radio::stop() { player_.stop(); }

void Radio::set_volume(float v)
{
    volume_ = v < 0 ? 0 : v > 1 ? 1 : v;
    player_.set_volume(volume_);
}

bool Radio::plays(const ss::Status &s)
{
    return s.phase == ss::Phase::Connecting || s.phase == ss::Phase::Buffering || s.phase == ss::Phase::Reconnecting || s.phase == ss::Phase::Playing;
}

static const wchar_t *why(ss::Trouble t)
{
    switch (t) {
    case ss::Trouble::None: return L"";
    case ss::Trouble::NoSuchHost: return L"서버를 찾을 수 없습니다";
    case ss::Trouble::NoAnswer: return L"방송국이 응답하지 않습니다";
    case ss::Trouble::Denied: return L"방송국이 연결을 거절했습니다";
    case ss::Trouble::NotFound: return L"주소에 방송이 없습니다";
    case ss::Trouble::Busy: return L"방송국 서버에 문제가 있습니다";
    case ss::Trouble::NotSound: return L"이 주소는 방송이 아닙니다";
    case ss::Trouble::Unsupported: return L"재생할 수 없는 형식입니다";
    case ss::Trouble::BrokeOff: return L"연결이 끊겼습니다";
    case ss::Trouble::Other: break;
    }
    return L"재생할 수 없습니다";
}

std::wstring Radio::say(const ss::Status &s)
{
    std::wstring t;
    switch (s.phase) {
    case ss::Phase::Stopped: return L"";
    case ss::Phase::Connecting: t = s.trouble == ss::Trouble::None ? L"연결 중…" : std::wstring(why(s.trouble)) + L". 다시 연결 중…"; break;
    case ss::Phase::Buffering: t = L"소리를 모으는 중…"; break;
    case ss::Phase::Reconnecting: t = L"연결이 끊겨 다시 연결 중…"; break;
    case ss::Phase::Paused: t = s.receiving && s.shifts ? L"일시정지, 방송은 계속 받는 중" : L"일시정지"; break;
    case ss::Phase::Ended: t = L"끝"; break;
    case ss::Phase::Failed: t = why(s.trouble); break;
    case ss::Phase::Playing:
        t = s.live ? L"생방송" : L"파일";
        if (!s.codec.empty()) {
            t += L", " + std::wstring(s.codec.begin(), s.codec.end());
            if (s.kbps > 0) {
                t += L" " + std::to_wstring(s.kbps) + L" kbps";
            }
        }
        if (s.certificate_failed) {
            t += L" (인증서 확인 안 됨)";
        }
        break;
    }
    if (!s.device) {
        t = L"소리를 낼 장치가 없습니다";
    }
    return t;
}
