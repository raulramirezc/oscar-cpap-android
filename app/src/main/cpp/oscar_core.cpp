#include <jni.h>
#include <android/log.h>
#include <dirent.h>
#include <sys/stat.h>

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <locale>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "OscarCore", __VA_ARGS__)

namespace {

struct RespEvent {
    float timeSec = 0.0f;
    float durationSec = 10.0f;
    std::string type;
    std::string label;
};

struct SessionState {
    std::string id = "demo_0";
    std::string title = "Demo 8h";
    std::string sourceInfo = "Motor C++17 NDK";
    std::string startDate = "2026-11-30";
    std::string startTime = "23:00:00";
    bool isRealData = false;

    float durationSec = 0.0f;
    float flowHz = 25.0f;
    float pressHz = 1.0f;
    float leakHz = 1.0f;
    float spo2Hz = 1.0f;

    std::vector<float> flow;
    std::vector<float> pressure;
    std::vector<float> leak;
    std::vector<float> spo2;
    std::vector<RespEvent> events;

    // Estadisticas clinicas
    float ahi = 0.0f;
    float oai = 0.0f;
    float cai = 0.0f;
    float hi = 0.0f;
    float pressMed = 0.0f;
    float press95 = 0.0f;
    float pressMax = 0.0f;
    float leakMed = 0.0f;
    float leak95 = 0.0f;
    float leakLargePct = 0.0f;
    float spo2Min = 0.0f;
    float spo2Med = 0.0f;
    int score = 90;
    int filesLoaded = 0;
};

std::mutex g_mutex;
SessionState g_session;

std::string trim(const std::string& s) {
    size_t a = 0;
    while (a < s.size() && std::isspace(static_cast<unsigned char>(s[a]))) a++;
    size_t b = s.size();
    while (b > a && std::isspace(static_cast<unsigned char>(s[b - 1]))) b--;
    return s.substr(a, b - a);
}

std::string toLower(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return s;
}

std::string asciiSlice(const std::vector<uint8_t>& buf, size_t off, size_t len) {
    if (off >= buf.size()) return "";
    size_t safeLen = std::min(len, buf.size() - off);
    return trim(std::string(reinterpret_cast<const char*>(buf.data() + off), safeLen));
}

double parseDouble(const std::string& s, double defVal) {
    if (s.empty()) return defVal;
    char* endp = nullptr;
    double v = std::strtod(s.c_str(), &endp);
    if (endp == s.c_str() || !std::isfinite(v)) return defVal;
    return v;
}

int parseInt(const std::string& s, int defVal) {
    if (s.empty()) return defVal;
    char* endp = nullptr;
    long v = std::strtol(s.c_str(), &endp, 10);
    if (endp == s.c_str()) return defVal;
    return static_cast<int>(v);
}

std::string jsonEscape(const std::string& s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += ""; break;
            case '\t': out += " "; break;
            default:
                if (static_cast<unsigned char>(c) >= 0x20) out += c;
                break;
        }
    }
    return out;
}

float calcPercentile(const std::vector<float>& data, float pct, float fallback, float minValid = -1e9f) {
    if (data.empty()) return fallback;
    size_t step = std::max<size_t>(1, data.size() / 4000);
    std::vector<float> sample;
    sample.reserve(data.size() / step + 1);
    for (size_t i = 0; i < data.size(); i += step) {
        float v = data[i];
        if (std::isfinite(v) && v >= minValid) sample.push_back(v);
    }
    if (sample.empty()) return fallback;
    std::sort(sample.begin(), sample.end());
    size_t idx = static_cast<size_t>(std::clamp(pct, 0.0f, 1.0f) * static_cast<float>(sample.size() - 1));
    return sample[idx];
}

struct ParsedEdf {
    bool ok = false;
    std::string startDate;
    std::string startTime;
    double durationSec = 0.0;
    std::vector<std::string> labels;

    std::vector<float> flow;
    float flowHz = 0.0f;
    std::vector<float> pressure;
    float pressHz = 0.0f;
    std::vector<float> leak;
    float leakHz = 0.0f;
    std::vector<float> spo2;
    float spo2Hz = 0.0f;
    std::vector<RespEvent> events;
};

void parseTalBlock(const uint8_t* ptr, size_t len, float timeOffsetSec, std::vector<RespEvent>& outEvents) {
    size_t pos = 0;
    while (pos < len) {
        while (pos < len && ptr[pos] == 0) pos++;
        if (pos >= len) break;
        size_t end = pos;
        while (end < len && ptr[end] != 0) end++;
        std::string tal(reinterpret_cast<const char*>(ptr + pos), end - pos);
        pos = end + 1;

        if (tal.empty() || (tal[0] != '+' && tal[0] != '-')) continue;
        size_t sep20 = tal.find('\x14');
        if (sep20 == std::string::npos) continue;

        std::string head = tal.substr(0, sep20);
        double onset = 0.0;
        double dur = 0.0;
        size_t sep21 = head.find('\x15');
        if (sep21 != std::string::npos) {
            onset = parseDouble(head.substr(0, sep21), 0.0);
            dur = parseDouble(head.substr(sep21 + 1), 0.0);
        } else {
            onset = parseDouble(head, 0.0);
        }

        size_t cur = sep20 + 1;
        while (cur < tal.size()) {
            size_t next20 = tal.find('\x14', cur);
            if (next20 == std::string::npos) next20 = tal.size();
            std::string desc = trim(tal.substr(cur, next20 - cur));
            cur = next20 + 1;

            if (desc.empty()) continue;
            std::string low = toLower(desc);
            if (low.find("recording") != std::string::npos) continue;

            std::string code;
            if (low.find("obstructive") != std::string::npos) code = "OA";
            else if (low.find("central") != std::string::npos || low.find("clear airway") != std::string::npos) code = "CA";
            else if (low.find("hypopnea") != std::string::npos) code = "H";
            else if (low.find("rera") != std::string::npos) code = "RE";
            else if (low.find("apnea") != std::string::npos) code = "OA";
            else continue;

            RespEvent ev;
            ev.timeSec = std::max(0.0f, static_cast<float>(onset) + timeOffsetSec);
            ev.durationSec = std::clamp(static_cast<float>(dur > 1.0 ? dur : 12.0), 4.0f, 90.0f);
            ev.type = code;
            ev.label = desc;
            outEvents.push_back(ev);
        }
    }
}

ParsedEdf parseEdfFile(const std::string& path, float timeOffsetSec) {
    ParsedEdf res;
    std::ifstream ifs(path, std::ios::binary | std::ios::ate);
    if (!ifs.is_open()) return res;
    std::streamsize sz = ifs.tellg();
    if (sz < 256 || sz > 120 * 1024 * 1024) return res;
    ifs.seekg(0, std::ios::beg);

    std::vector<uint8_t> raw(static_cast<size_t>(sz));
    if (!ifs.read(reinterpret_cast<char*>(raw.data()), sz)) return res;

    res.startDate = asciiSlice(raw, 168, 8);
    res.startTime = asciiSlice(raw, 176, 8);
    int headerBytes = parseInt(asciiSlice(raw, 184, 8), 256);
    int numRecords = parseInt(asciiSlice(raw, 236, 8), -1);
    double recordDuration = std::max(0.001, parseDouble(asciiSlice(raw, 244, 8), 1.0));
    int numSignals = parseInt(asciiSlice(raw, 252, 4), 0);

    if (numSignals <= 0 || numSignals > 128 || headerBytes < 256 || static_cast<size_t>(headerBytes) > raw.size()) {
        return res;
    }

    std::vector<std::string> labels(numSignals);
    std::vector<std::string> dims(numSignals);
    std::vector<double> pMin(numSignals), pMax(numSignals), dMin(numSignals), dMax(numSignals);
    std::vector<int> spr(numSignals);

    size_t baseLabel = 256;
    size_t baseDim = baseLabel + numSignals * (16 + 80);
    size_t basePMin = baseDim + numSignals * 8;
    size_t basePMax = basePMin + numSignals * 8;
    size_t baseDMin = basePMax + numSignals * 8;
    size_t baseDMax = baseDMin + numSignals * 8;
    size_t baseSpr = baseDMax + numSignals * 8 + numSignals * 80;

    size_t bytesPerRecord = 0;
    for (int s = 0; s < numSignals; s++) {
        labels[s] = asciiSlice(raw, baseLabel + s * 16, 16);
        dims[s] = toLower(asciiSlice(raw, baseDim + s * 8, 8));
        pMin[s] = parseDouble(asciiSlice(raw, basePMin + s * 8, 8), -1.0);
        pMax[s] = parseDouble(asciiSlice(raw, basePMax + s * 8, 8), 1.0);
        dMin[s] = parseDouble(asciiSlice(raw, baseDMin + s * 8, 8), -32768.0);
        dMax[s] = parseDouble(asciiSlice(raw, baseDMax + s * 8, 8), 32767.0);
        spr[s] = std::max(0, parseInt(asciiSlice(raw, baseSpr + s * 8, 8), 0));
        bytesPerRecord += static_cast<size_t>(spr[s]) * 2;
    }

    if (bytesPerRecord == 0) return res;
    size_t avail = raw.size() - static_cast<size_t>(headerBytes);
    int computedRecords = static_cast<int>(avail / bytesPerRecord);
    if (numRecords <= 0 || numRecords > computedRecords) numRecords = computedRecords;
    if (numRecords <= 0) return res;

    res.labels = labels;
    res.durationSec = static_cast<double>(numRecords) * recordDuration;

    int flowIdx = -1, pressIdx = -1, leakIdx = -1, spo2Idx = -1, annotIdx = -1;
    for (int s = 0; s < numSignals; s++) {
        std::string low = toLower(labels[s]);
        if (low.find("annotation") != std::string::npos) {
            annotIdx = s;
        } else if (flowIdx < 0 && low.find("flow") != std::string::npos && low.find("lim") == std::string::npos) {
            flowIdx = s;
        } else if (pressIdx < 0 && (low.find("maskpress") != std::string::npos || low.find("press") != std::string::npos)) {
            pressIdx = s;
        } else if (leakIdx < 0 && low.find("leak") != std::string::npos) {
            leakIdx = s;
        } else if (spo2Idx < 0 && (low.find("spo2") != std::string::npos || low.find("ox") != std::string::npos)) {
            spo2Idx = s;
        }
    }

    // Fallback si es un EDF generico sin nombres estandar
    if (flowIdx < 0 && pressIdx < 0 && leakIdx < 0 && spo2Idx < 0 && annotIdx < 0) {
        flowIdx = 0;
        if (numSignals > 1) pressIdx = 1;
        if (numSignals > 2) leakIdx = 2;
    }

    auto calcUnitScale = [&](int idx) -> float {
        if (idx < 0) return 1.0f;
        const std::string& d = dims[idx];
        if (d == "l/s" || d == "l/sec" || d == "liters/sec") return 60.0f;
        return 1.0f;
    };

    float flowScale = calcUnitScale(flowIdx);
    float leakScale = calcUnitScale(leakIdx);

    if (flowIdx >= 0 && spr[flowIdx] > 0) {
        res.flow.reserve(static_cast<size_t>(numRecords) * spr[flowIdx]);
        res.flowHz = static_cast<float>(spr[flowIdx] / recordDuration);
    }
    if (pressIdx >= 0 && spr[pressIdx] > 0) {
        res.pressure.reserve(static_cast<size_t>(numRecords) * spr[pressIdx]);
        res.pressHz = static_cast<float>(spr[pressIdx] / recordDuration);
    }
    if (leakIdx >= 0 && spr[leakIdx] > 0) {
        res.leak.reserve(static_cast<size_t>(numRecords) * spr[leakIdx]);
        res.leakHz = static_cast<float>(spr[leakIdx] / recordDuration);
    }
    if (spo2Idx >= 0 && spr[spo2Idx] > 0) {
        res.spo2.reserve(static_cast<size_t>(numRecords) * spr[spo2Idx]);
        res.spo2Hz = static_cast<float>(spr[spo2Idx] / recordDuration);
    }

    std::vector<double> gain(numSignals), offset(numSignals);
    for (int s = 0; s < numSignals; s++) {
        double dr = (dMax[s] - dMin[s]);
        if (std::abs(dr) < 1e-9) dr = 1.0;
        gain[s] = (pMax[s] - pMin[s]) / dr;
        offset[s] = pMin[s] - dMin[s] * gain[s];
    }

    size_t cursor = static_cast<size_t>(headerBytes);
    for (int r = 0; r < numRecords; r++) {
        for (int s = 0; s < numSignals; s++) {
            size_t n = static_cast<size_t>(spr[s]);
            size_t chunkBytes = n * 2;
            if (cursor + chunkBytes > raw.size()) break;

            if (s == annotIdx) {
                parseTalBlock(raw.data() + cursor, chunkBytes, timeOffsetSec, res.events);
            } else if (s == flowIdx || s == pressIdx || s == leakIdx || s == spo2Idx) {
                auto& dst = (s == flowIdx) ? res.flow : (s == pressIdx) ? res.pressure : (s == leakIdx) ? res.leak : res.spo2;
                float uScale = (s == flowIdx) ? flowScale : (s == leakIdx) ? leakScale : 1.0f;
                double g = gain[s];
                double o = offset[s];
                for (size_t k = 0; k < n; k++) {
                    int16_t dig = 0;
                    std::memcpy(&dig, raw.data() + cursor + k * 2, 2);
                    float val = static_cast<float>((static_cast<double>(dig) * g + o) * uScale);
                    dst.push_back(val);
                }
            }
            cursor += chunkBytes;
        }
    }

    res.ok = true;
    return res;
}

void detectFallbackEvents(SessionState& st) {
    if (!st.events.empty() || st.flow.size() < 200 || st.flowHz <= 0.1f) return;

    size_t step = std::max<size_t>(1, st.flow.size() / 6000);
    double sumAbs = 0.0;
    size_t cnt = 0;
    for (size_t i = 0; i < st.flow.size(); i += step) {
        sumAbs += std::abs(st.flow[i]);
        cnt++;
    }
    float meanAmp = static_cast<float>(sumAbs / std::max<size_t>(1, cnt));
    float oaThresh = meanAmp * 0.22f;
    float hThresh = meanAmp * 0.48f;
    if (oaThresh < 0.01f) return;

    size_t win = std::max<size_t>(1, static_cast<size_t>(st.flowHz * 2.0f));
    int lowStart = -1;
    bool deepDrop = false;

    for (size_t i = 0; i + win < st.flow.size() && st.events.size() < 120; i += win) {
        float avg = 0.0f;
        for (size_t k = 0; k < win; k++) avg += std::abs(st.flow[i + k]);
        avg /= static_cast<float>(win);

        if (avg < hThresh) {
            if (lowStart < 0) {
                lowStart = static_cast<int>(i);
                deepDrop = false;
            }
            if (avg < oaThresh) deepDrop = true;
        } else if (lowStart >= 0) {
            float dur = static_cast<float>(i - static_cast<size_t>(lowStart)) / st.flowHz;
            if (dur >= 10.0f && dur <= 55.0f) {
                RespEvent ev;
                ev.timeSec = static_cast<float>(lowStart) / st.flowHz;
                ev.durationSec = dur;
                ev.type = deepDrop ? "OA" : "H";
                ev.label = deepDrop ? "Apnea Detectada (Flujo)" : "Hipopnea Detectada";
                st.events.push_back(ev);
            }
            lowStart = -1;
        }
    }
}

void computeClinicalStats(SessionState& st) {
    float hours = std::max(0.05f, st.durationSec / 3600.0f);
    int oa = 0, ca = 0, h = 0;
    for (const auto& ev : st.events) {
        if (ev.type == "OA" || ev.type == "UA") oa++;
        else if (ev.type == "CA") ca++;
        else if (ev.type == "H") h++;
    }
    st.oai = oa / hours;
    st.cai = ca / hours;
    st.hi = h / hours;
    st.ahi = (oa + ca + h) / hours;

    st.pressMed = calcPercentile(st.pressure, 0.50f, 0.0f, 0.1f);
    st.press95 = calcPercentile(st.pressure, 0.95f, st.pressMed, 0.1f);
    st.pressMax = calcPercentile(st.pressure, 1.00f, st.press95, 0.1f);

    st.leakMed = calcPercentile(st.leak, 0.50f, 0.0f, 0.0f);
    st.leak95 = calcPercentile(st.leak, 0.95f, st.leakMed, 0.0f);
    if (!st.leak.empty()) {
        size_t over = 0;
        for (float l : st.leak) if (l > 24.0f) over++;
        st.leakLargePct = 100.0f * static_cast<float>(over) / static_cast<float>(st.leak.size());
    } else {
        st.leakLargePct = 0.0f;
    }

    st.spo2Min = calcPercentile(st.spo2, 0.01f, 0.0f, 50.0f);
    st.spo2Med = calcPercentile(st.spo2, 0.50f, 0.0f, 50.0f);

    // Score SleepHQ-style (0-100): Uso (70 pts) + IAH (20 pts) + Fugas (10 pts)
    float usagePts = std::min(70.0f, (hours / 7.0f) * 70.0f);
    float ahiPts = std::clamp(20.0f - std::max(0.0f, st.ahi - 1.0f) * 2.5f, 0.0f, 20.0f);
    float leakPts = std::clamp(10.0f - std::max(0.0f, st.leak95 - 12.0f) * 0.45f, 0.0f, 10.0f);
    st.score = static_cast<int>(std::round(std::clamp(usagePts + ahiPts + leakPts, 0.0f, 100.0f)));
}

void generateDemoInternal(SessionState& st, int dayOffset) {
    st = SessionState();
    st.isRealData = false;
    st.id = "demo_" + std::to_string(dayOffset);
    int dayNum = 30 - dayOffset;
    char dateBuf[32];
    std::snprintf(dateBuf, sizeof(dateBuf), "2026-11-%02d", std::max(1, dayNum));
    st.startDate = dateBuf;
    st.startTime = "23:10:00";
    st.title = std::string("Demo · ") + dateBuf;

    // Variacion determinista por noche
    float hours = 7.4f + 0.65f * std::sin(dayOffset * 1.15f);
    st.durationSec = std::round(hours * 3600.0f);
    st.flowHz = 12.5f; // ~330,000 muestras por noche en demo (fluido en C++)
    st.pressHz = 1.0f;
    st.leakHz = 1.0f;
    st.spo2Hz = 1.0f;

    int eventCount = 6 + ((dayOffset * 5 + 3) % 14);
    for (int e = 0; e < eventCount; e++) {
        RespEvent ev;
        float frac = (static_cast<float>(e) + 0.6f) / static_cast<float>(eventCount + 0.4f);
        ev.timeSec = frac * st.durationSec + 180.0f * std::sin(static_cast<float>(e * 3 + dayOffset));
        ev.timeSec = std::clamp(ev.timeSec, 600.0f, st.durationSec - 300.0f);
        ev.durationSec = 11.0f + static_cast<float>((e * 7 + dayOffset * 3) % 14);
        int kind = (e + dayOffset) % 5;
        if (kind == 0 || kind == 1) {
            ev.type = "OA";
            ev.label = "Apnea Obstructiva";
        } else if (kind == 2 || kind == 3) {
            ev.type = "H";
            ev.label = "Hipopnea";
        } else {
            ev.type = "CA";
            ev.label = "Apnea Central (Clear Airway)";
        }
        st.events.push_back(ev);
    }
    std::sort(st.events.begin(), st.events.end(),
              [](const RespEvent& a, const RespEvent& b) { return a.timeSec < b.timeSec; });

    size_t nFlow = static_cast<size_t>(st.durationSec * st.flowHz);
    size_t nSec = static_cast<size_t>(st.durationSec);
    st.flow.resize(nFlow);
    st.pressure.resize(nSec);
    st.leak.resize(nSec);
    st.spo2.resize(nSec);

    // Puntero deslizante para evitar O(N * E)
    size_t evPtr = 0;
    for (size_t i = 0; i < nFlow; i++) {
        float t = static_cast<float>(i) / st.flowHz;
        while (evPtr < st.events.size() && t > st.events[evPtr].timeSec + st.events[evPtr].durationSec) {
            evPtr++;
        }

        float respFreq = 0.235f + 0.025f * std::sin(t / 780.0f + dayOffset);
        float phase = 2.0f * 3.1415926f * respFreq * t;
        // Forma de onda fisiologica asimetrica (inspiracion redondeada + espiracion exponencial)
        float wave = std::sin(phase) + 0.22f * std::sin(2.0f * phase - 0.4f);
        float amp = 25.0f + 4.5f * std::sin(t / 520.0f);

        if (evPtr < st.events.size() && t >= st.events[evPtr].timeSec) {
            const auto& ev = st.events[evPtr];
            if (ev.type == "H") amp *= 0.36f;
            else amp *= 0.07f;
        }
        st.flow[i] = amp * wave;
    }

    for (size_t s = 0; s < nSec; s++) {
        float t = static_cast<float>(s);
        float baseP = 8.2f + 1.2f * std::sin(t / 2200.0f + dayOffset * 0.5f);
        float boost = 0.0f;
        float desat = 0.0f;
        for (const auto& ev : st.events) {
            if (t >= ev.timeSec && t <= ev.timeSec + 220.0f && ev.type == "OA") {
                float decay = 1.0f - (t - ev.timeSec) / 220.0f;
                boost = std::max(boost, 2.6f * decay);
            }
            if (t >= ev.timeSec + 10.0f && t <= ev.timeSec + 55.0f) {
                float d = 1.0f - std::abs((t - (ev.timeSec + 30.0f)) / 25.0f);
                desat = std::max(desat, (ev.type == "OA" ? 4.8f : 2.8f) * std::max(0.0f, d));
            }
        }
        st.pressure[s] = std::clamp(baseP + boost, 5.0f, 16.5f);

        float leakBurst = (s > nSec / 2 && s < nSec / 2 + 1600) ? (9.0f + (dayOffset % 4) * 3.5f) : 0.0f;
        st.leak[s] = std::max(0.0f, 3.2f + 2.4f * std::sin(t / 1300.0f + dayOffset) + leakBurst);
        st.spo2[s] = std::clamp(97.2f + 0.5f * std::sin(t / 900.0f) - desat, 84.0f, 100.0f);
    }

    st.filesLoaded = 0;
    st.sourceInfo = "Simulacion Fisiologica C++17 NDK · " + std::to_string(nFlow) + " muestras";
    computeClinicalStats(st);
}

const std::vector<float>& getTrackVec(int trackId) {
    switch (trackId) {
        case 0: return g_session.flow;
        case 1: return g_session.pressure;
        case 2: return g_session.leak;
        default: return g_session.spo2;
    }
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_oscarcpap_android_nativebridge_OscarNativeBridge_nativeGenerateDemoNight(
    JNIEnv*, jobject, jint dayOffset) {
    std::lock_guard<std::mutex> lock(g_mutex);
    generateDemoInternal(g_session, static_cast<int>(dayOffset));
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_oscarcpap_android_nativebridge_OscarNativeBridge_nativeLoadSingleEdf(
    JNIEnv* env, jobject, jstring jPath, jstring jLabel) {
    const char* cPath = env->GetStringUTFChars(jPath, nullptr);
    const char* cLabel = env->GetStringUTFChars(jLabel, nullptr);
    std::string path(cPath ? cPath : "");
    std::string label(cLabel ? cLabel : "EDF");
    if (cPath) env->ReleaseStringUTFChars(jPath, cPath);
    if (cLabel) env->ReleaseStringUTFChars(jLabel, cLabel);

    ParsedEdf p = parseEdfFile(path, 0.0f);
    if (!p.ok) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(g_mutex);
    g_session = SessionState();
    g_session.isRealData = true;
    g_session.id = label;
    g_session.title = label;
    g_session.startDate = p.startDate.empty() ? label : p.startDate;
    g_session.startTime = p.startTime.empty() ? "00:00:00" : p.startTime;
    g_session.durationSec = static_cast<float>(p.durationSec);
    g_session.flow = std::move(p.flow);
    g_session.flowHz = p.flowHz > 0 ? p.flowHz : 25.0f;
    g_session.pressure = std::move(p.pressure);
    g_session.pressHz = p.pressHz > 0 ? p.pressHz : 1.0f;
    g_session.leak = std::move(p.leak);
    g_session.leakHz = p.leakHz > 0 ? p.leakHz : 1.0f;
    g_session.spo2 = std::move(p.spo2);
    g_session.spo2Hz = p.spo2Hz > 0 ? p.spo2Hz : 1.0f;
    g_session.events = std::move(p.events);
    g_session.filesLoaded = 1;

    detectFallbackEvents(g_session);
    computeClinicalStats(g_session);
    g_session.sourceInfo = "EDF Real C++17 · " + std::to_string(g_session.flow.size()) + " muestras flujo";
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_oscarcpap_android_nativebridge_OscarNativeBridge_nativeLoadNightDirectory(
    JNIEnv* env, jobject, jstring jDir, jstring jLabel) {
    const char* cDir = env->GetStringUTFChars(jDir, nullptr);
    const char* cLabel = env->GetStringUTFChars(jLabel, nullptr);
    std::string dirPath(cDir ? cDir : "");
    std::string label(cLabel ? cLabel : "Noche");
    if (cDir) env->ReleaseStringUTFChars(jDir, cDir);
    if (cLabel) env->ReleaseStringUTFChars(jLabel, cLabel);

    DIR* dir = opendir(dirPath.c_str());
    if (!dir) return JNI_FALSE;

    std::vector<std::string> files;
    struct dirent* ent;
    while ((ent = readdir(dir)) != nullptr) {
        std::string name(ent->d_name);
        std::string low = toLower(name);
        if (low.size() > 4 && low.substr(low.size() - 4) == ".edf") {
            files.push_back(name);
        }
    }
    closedir(dir);

    if (files.empty()) return JNI_FALSE;
    std::sort(files.begin(), files.end());

    SessionState next;
    next.isRealData = true;
    next.id = label;
    next.title = "Noche " + label;
    next.startDate = label;
    next.startTime = "23:00:00";

    float brpOffset = 0.0f;
    float pldOffset = 0.0f;
    float sadOffset = 0.0f;
    float eveOffset = 0.0f;
    float maxDur = 0.0f;

    for (const auto& fname : files) {
        std::string low = toLower(fname);
        std::string full = dirPath + "/" + fname;

        bool isEve = low.find("eve") != std::string::npos;
        bool isPld = low.find("pld") != std::string::npos;
        bool isSad = low.find("sad") != std::string::npos;
        bool isCsl = low.find("csl") != std::string::npos;
        if (isCsl) continue;

        float offset = isEve ? eveOffset : isPld ? pldOffset : isSad ? sadOffset : brpOffset;
        ParsedEdf p = parseEdfFile(full, offset);
        if (!p.ok) continue;
        next.filesLoaded++;

        if (next.startTime == "23:00:00" && !p.startTime.empty()) {
            next.startTime = p.startTime;
        }
        if (!p.startDate.empty() && next.startDate == label) {
            next.startDate = p.startDate;
        }

        if (!p.flow.empty()) {
            next.flow.insert(next.flow.end(), p.flow.begin(), p.flow.end());
            next.flowHz = p.flowHz;
            brpOffset += static_cast<float>(p.durationSec);
            maxDur = std::max(maxDur, brpOffset);
        }
        if (!p.pressure.empty()) {
            // Preferir presion de PLD si ya existe o de BRP
            if (isPld || next.pressure.empty()) {
                if (isPld && pldOffset == 0.0f && !next.pressure.empty()) {
                    next.pressure.clear();
                }
                next.pressure.insert(next.pressure.end(), p.pressure.begin(), p.pressure.end());
                next.pressHz = p.pressHz;
            }
        }
        if (!p.leak.empty()) {
            next.leak.insert(next.leak.end(), p.leak.begin(), p.leak.end());
            next.leakHz = p.leakHz;
        }
        if (!p.spo2.empty()) {
            next.spo2.insert(next.spo2.end(), p.spo2.begin(), p.spo2.end());
            next.spo2Hz = p.spo2Hz;
            sadOffset += static_cast<float>(p.durationSec);
            maxDur = std::max(maxDur, sadOffset);
        }
        if (!p.events.empty()) {
            next.events.insert(next.events.end(), p.events.begin(), p.events.end());
        }
        if (isPld) {
            pldOffset += static_cast<float>(p.durationSec);
            maxDur = std::max(maxDur, pldOffset);
        }
        if (isEve) {
            eveOffset += static_cast<float>(p.durationSec);
        }
        maxDur = std::max(maxDur, static_cast<float>(p.durationSec));
    }

    if (next.filesLoaded == 0) return JNI_FALSE;
    next.durationSec = std::max(1.0f, maxDur);
    std::sort(next.events.begin(), next.events.end(),
              [](const RespEvent& a, const RespEvent& b) { return a.timeSec < b.timeSec; });

    detectFallbackEvents(next);
    computeClinicalStats(next);

    next.sourceInfo = "SD Real C++17 · " + std::to_string(next.filesLoaded) + " EDF · " +
                      std::to_string(next.flow.size()) + " muestras flujo";

    std::lock_guard<std::mutex> lock(g_mutex);
    g_session = std::move(next);
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_oscarcpap_android_nativebridge_OscarNativeBridge_nativeGetSessionJson(
    JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    std::ostringstream ss;
    ss.imbue(std::locale::classic());
    ss << std::fixed << std::setprecision(3);

    ss << "{";
    ss << "\"id\":\"" << jsonEscape(g_session.id) << "\",";
    ss << "\"title\":\"" << jsonEscape(g_session.title) << "\",";
    ss << "\"sourceInfo\":\"" << jsonEscape(g_session.sourceInfo) << "\",";
    ss << "\"startDate\":\"" << jsonEscape(g_session.startDate) << "\",";
    ss << "\"startTime\":\"" << jsonEscape(g_session.startTime) << "\",";
    ss << "\"isRealData\":" << (g_session.isRealData ? "true" : "false") << ",";
    ss << "\"durationSec\":" << g_session.durationSec << ",";
    ss << "\"flowCount\":" << g_session.flow.size() << ",";
    ss << "\"pressCount\":" << g_session.pressure.size() << ",";
    ss << "\"leakCount\":" << g_session.leak.size() << ",";
    ss << "\"spo2Count\":" << g_session.spo2.size() << ",";
    ss << "\"flowHz\":" << g_session.flowHz << ",";
    ss << "\"ahi\":" << g_session.ahi << ",";
    ss << "\"oai\":" << g_session.oai << ",";
    ss << "\"cai\":" << g_session.cai << ",";
    ss << "\"hi\":" << g_session.hi << ",";
    ss << "\"pressMed\":" << g_session.pressMed << ",";
    ss << "\"press95\":" << g_session.press95 << ",";
    ss << "\"pressMax\":" << g_session.pressMax << ",";
    ss << "\"leakMed\":" << g_session.leakMed << ",";
    ss << "\"leak95\":" << g_session.leak95 << ",";
    ss << "\"leakLargePct\":" << g_session.leakLargePct << ",";
    ss << "\"spo2Min\":" << g_session.spo2Min << ",";
    ss << "\"spo2Med\":" << g_session.spo2Med << ",";
    ss << "\"score\":" << g_session.score << ",";
    ss << "\"events\":[";
    for (size_t i = 0; i < g_session.events.size(); i++) {
        const auto& ev = g_session.events[i];
        if (i > 0) ss << ",";
        ss << "{\"t\":" << ev.timeSec
           << ",\"d\":" << ev.durationSec
           << ",\"type\":\"" << jsonEscape(ev.type)
           << "\",\"label\":\"" << jsonEscape(ev.label) << "\"}";
    }
    ss << "]}";

    return env->NewStringUTF(ss.str().c_str());
}

JNIEXPORT jfloatArray JNICALL
Java_com_oscarcpap_android_nativebridge_OscarNativeBridge_nativeDecimateTrack(
    JNIEnv* env, jobject, jint trackId, jfloat startSec, jfloat endSec, jint targetPoints) {
    std::lock_guard<std::mutex> lock(g_mutex);
    const auto& vec = getTrackVec(trackId);
    if (vec.empty() || g_session.durationSec <= 0.0f) {
        return env->NewFloatArray(0);
    }

    int lastIdx = static_cast<int>(vec.size()) - 1;
    int sIdx = std::clamp(static_cast<int>((startSec / g_session.durationSec) * lastIdx), 0, lastIdx);
    int eIdx = std::clamp(static_cast<int>((endSec / g_session.durationSec) * lastIdx), sIdx, lastIdx);
    int count = eIdx - sIdx + 1;
    int target = std::clamp(static_cast<int>(targetPoints), 3, 2400);

    std::vector<float> out;
    float idxSpan = static_cast<float>(std::max(1, eIdx - sIdx));

    if (count <= target) {
        out.reserve(static_cast<size_t>(count) * 2);
        for (int i = sIdx; i <= eIdx; i++) {
            out.push_back(static_cast<float>(i - sIdx) / idxSpan);
            out.push_back(vec[i]);
        }
    } else {
        out.reserve(static_cast<size_t>(target) * 2);
        out.push_back(0.0f);
        out.push_back(vec[sIdx]);

        double bucketSize = static_cast<double>(count - 2) / static_cast<double>(target - 2);
        int aIdx = sIdx;

        for (int i = 0; i < target - 2; i++) {
            int avgStart = std::min(eIdx, sIdx + static_cast<int>(std::floor((i + 1) * bucketSize)) + 1);
            int avgEnd = std::min(eIdx + 1, sIdx + static_cast<int>(std::floor((i + 2) * bucketSize)) + 1);
            int avgLen = std::max(1, avgEnd - avgStart);

            double avgX = 0.0, avgY = 0.0;
            for (int j = avgStart; j < avgEnd; j++) {
                avgX += j;
                avgY += vec[j];
            }
            avgX /= avgLen;
            avgY /= avgLen;

            int rangeOffs = std::min(eIdx, sIdx + static_cast<int>(std::floor(i * bucketSize)) + 1);
            int rangeTo = std::min(eIdx, sIdx + static_cast<int>(std::floor((i + 1) * bucketSize)) + 1);

            double ax = static_cast<double>(aIdx);
            double ay = static_cast<double>(vec[aIdx]);
            double maxArea = -1.0;
            int maxIdx = rangeOffs;

            for (int j = rangeOffs; j < rangeTo; j++) {
                double area = std::abs((ax - avgX) * (vec[j] - ay) - (ax - j) * (avgY - ay));
                if (area > maxArea) {
                    maxArea = area;
                    maxIdx = j;
                }
            }
            out.push_back(static_cast<float>(maxIdx - sIdx) / idxSpan);
            out.push_back(vec[maxIdx]);
            aIdx = maxIdx;
        }

        out.push_back(1.0f);
        out.push_back(vec[eIdx]);
    }

    jfloatArray jOut = env->NewFloatArray(static_cast<jsize>(out.size()));
    if (jOut) {
        env->SetFloatArrayRegion(jOut, 0, static_cast<jsize>(out.size()), out.data());
    }
    return jOut;
}

JNIEXPORT jfloat JNICALL
Java_com_oscarcpap_android_nativebridge_OscarNativeBridge_nativeSampleAt(
    JNIEnv*, jobject, jint trackId, jfloat timeSec) {
    std::lock_guard<std::mutex> lock(g_mutex);
    const auto& vec = getTrackVec(trackId);
    if (vec.empty() || g_session.durationSec <= 0.0f) return NAN;
    int idx = std::clamp(
        static_cast<int>((timeSec / g_session.durationSec) * static_cast<float>(vec.size() - 1)),
        0,
        static_cast<int>(vec.size() - 1)
    );
    return vec[idx];
}

JNIEXPORT jobject JNICALL
Java_com_oscarcpap_android_nativebridge_OscarNativeBridge_nativeGetTrackDirectBuffer(
    JNIEnv* env, jobject, jint trackId) {
    std::lock_guard<std::mutex> lock(g_mutex);
    auto& vec = const_cast<std::vector<float>&>(getTrackVec(trackId));
    if (vec.empty()) return nullptr;
    return env->NewDirectByteBuffer(vec.data(), static_cast<jlong>(vec.size() * sizeof(float)));
}

} // extern "C"