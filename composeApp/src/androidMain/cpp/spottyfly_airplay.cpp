/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 *
 * The bridge between Kotlin and the AirPlay sender. The sender is single-threaded, so each session
 * has one thread that does all the talking; Kotlin only queues requests and fills the audio buffer.
 * Text crosses as UTF-8 bytes, since speaker names can hold anything.
 */
#include "raop_loop.h"
#include "raop_mdns.h"
#include "raop_sender.h"
#include "ring_buffer.h"

#include <jni.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

using namespace fxchain;

namespace {

constexpr int kConnecting = 0, kStreaming = 1, kEnded = 2;

struct Session {
    RaopLoop loop;
    // Interleaved stereo at the song's own rate: under a second, so pause and seek are felt soon.
    RingBuffer<int16_t> ring{65536};
    std::unique_ptr<RaopSender> sender;
    std::thread thread;
    std::mutex mutex;
    std::deque<std::function<void()>> requests;
    std::deque<std::string> log;
    std::atomic<int> state{kConnecting};
    std::atomic<bool> quit{false};

    void note(const std::string& line) {
        std::lock_guard<std::mutex> lock(mutex);
        if (log.size() >= 200) log.pop_front();
        log.push_back(line);
    }

    void ask(std::function<void()> request) {
        std::lock_guard<std::mutex> lock(mutex);
        requests.push_back(std::move(request));
    }

    void runRequests() {
        std::deque<std::function<void()>> now;
        {
            std::lock_guard<std::mutex> lock(mutex);
            now.swap(requests);
        }
        for (auto& request : now) request();
    }
};

std::string text(JNIEnv* env, jbyteArray bytes) {
    const jsize size = env->GetArrayLength(bytes);
    std::string out(static_cast<size_t>(size), '\0');
    if (size > 0) env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte*>(out.data()));
    return out;
}

jbyteArray bytes(JNIEnv* env, const std::string& value) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(value.size()));
    env->SetByteArrayRegion(out, 0, static_cast<jsize>(value.size()),
                            reinterpret_cast<const jbyte*>(value.data()));
    return out;
}

jobjectArray list(JNIEnv* env, const std::vector<std::string>& values) {
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(values.size()), env->FindClass("[B"), nullptr);
    for (size_t i = 0; i < values.size(); ++i) {
        jbyteArray item = bytes(env, values[i]);
        env->SetObjectArrayElement(out, static_cast<jsize>(i), item);
        env->DeleteLocalRef(item);
    }
    return out;
}

std::string field(std::string value) {
    std::replace(value.begin(), value.end(), '\t', ' ');
    return value;
}

Session* at(jlong handle) { return reinterpret_cast<Session*>(handle); }

} // namespace

#define AIRPLAY(name) Java_org_spotube_spotube_spottyfly_SpottyFlyAirPlayNative_##name

extern "C" {

/** One line per receiver: name, address, port, sign-in kind, AirPlay 2, password, id, model, flags, features. */
JNIEXPORT jobjectArray JNICALL AIRPLAY(browse)(JNIEnv* env, jobject, jint millis) {
    std::vector<std::string> lines;
    try {
        RaopBrowseOptions options;
        options.window = std::chrono::milliseconds(millis);
        for (const auto& r : raopBrowseReceivers(options)) {
            lines.push_back(field(r.name) + '\t' + (r.ip.empty() ? r.host : r.ip) + '\t' +
                            std::to_string(r.port()) + '\t' + std::to_string(static_cast<int>(r.auth)) + '\t' +
                            (r.airplay2 ? "1" : "0") + '\t' + (r.passwordRequired ? "1" : "0") + '\t' +
                            field(r.deviceId) + '\t' + field(r.model) + '\t' +
                            std::to_string(r.statusFlags) + '\t' + std::to_string(r.features));
        }
    } catch (const std::exception&) {
    }
    return list(env, lines);
}

JNIEXPORT jlong JNICALL AIRPLAY(open)(JNIEnv* env, jobject, jbyteArray host, jint port, jbyteArray name,
                                      jint auth, jboolean airplay2, jbyteArray deviceId) {
    auto session = std::make_unique<Session>();
    Session* s = session.get();
    const std::string to = text(env, host), called = text(env, name), id = text(env, deviceId);
    RaopEvents events;
    events.launched = [s](bool ok, const std::string& error) {
        s->state = ok ? kStreaming : kEnded;
        if (!ok) s->note("Couldn't start: " + error);
    };
    events.closed = [s] {
        s->state = kEnded;
        s->note("The session ended");
    };
    events.pinRequired = [s](const std::string&) {
        s->state = kEnded;
        s->note("The receiver asks for a PIN, which isn't supported yet");
    };
    s->sender = std::make_unique<RaopSender>(s->loop, events, [s](RaopLogLevel level, const std::string& line) {
        s->note((level == RaopLogLevel::Warn ? "warning: " : "") + line);
    });
    s->sender->attachRing(&s->ring);
    s->sender->setInputFormat(44100);
    s->sender->setIdentity({"SpottyFly", "AA:BB:CC:DD:EE:FF", "iPhone14,3"});
    s->sender->setAuth(static_cast<RaopDeviceInfo::Auth>(auth), airplay2 == JNI_TRUE, id, "", "");
    s->thread = std::thread([s, to, port, called] {
        try {
            s->sender->start(to, static_cast<uint16_t>(port), called);
            while (!s->quit) {
                s->runRequests();
                s->loop.pump(*s->sender, std::chrono::milliseconds(20));
            }
            s->sender->stop();
            // Give the goodbye a moment to leave.
            for (int i = 0; i < 10; ++i) s->loop.pump(*s->sender, std::chrono::milliseconds(20));
        } catch (const std::exception& e) {
            s->note(std::string("Stopped by an error: ") + e.what());
        }
        s->state = kEnded;
    });
    return reinterpret_cast<jlong>(session.release());
}

JNIEXPORT jint JNICALL AIRPLAY(state)(JNIEnv*, jobject, jlong handle) { return at(handle)->state; }

/** Adds stereo frames if there is room for them all. */
JNIEXPORT jboolean JNICALL AIRPLAY(write)(JNIEnv* env, jobject, jlong handle, jshortArray samples, jint count) {
    Session* s = at(handle);
    if (count <= 0 || count > env->GetArrayLength(samples)) return JNI_FALSE;
    if (s->ring.availableWrite() < static_cast<size_t>(count)) return JNI_FALSE;
    std::vector<int16_t> chunk(static_cast<size_t>(count));
    env->GetShortArrayRegion(samples, 0, count, reinterpret_cast<jshort*>(chunk.data()));
    return s->ring.tryPush(std::span<const int16_t>(chunk.data(), chunk.size())) ? JNI_TRUE : JNI_FALSE;
}

/** Stereo frames added but not yet sent. */
JNIEXPORT jint JNICALL AIRPLAY(buffered)(JNIEnv*, jobject, jlong handle) {
    Session* s = at(handle);
    // The sender's thread moves the read mark, so this can only be a near figure.
    const size_t held = s->ring.capacity() - s->ring.availableWrite();
    return static_cast<jint>(std::min(held, s->ring.capacity()) / 2);
}

JNIEXPORT void JNICALL AIRPLAY(format)(JNIEnv*, jobject, jlong handle, jint rate) {
    Session* s = at(handle);
    s->ask([s, rate] { s->sender->setInputFormat(static_cast<uint32_t>(rate)); });
}

JNIEXPORT void JNICALL AIRPLAY(nowPlaying)(JNIEnv* env, jobject, jlong handle, jbyteArray title, jbyteArray artist) {
    Session* s = at(handle);
    const std::string t = text(env, title), a = text(env, artist);
    s->ask([s, t, a] { s->sender->setNowPlaying(t, a, ""); });
}

JNIEXPORT void JNICALL AIRPLAY(volume)(JNIEnv*, jobject, jlong handle, jint percent) {
    Session* s = at(handle);
    s->ask([s, percent] { s->sender->setVolume(percent); });
}

JNIEXPORT jobjectArray JNICALL AIRPLAY(log)(JNIEnv* env, jobject, jlong handle) {
    Session* s = at(handle);
    std::vector<std::string> lines;
    {
        std::lock_guard<std::mutex> lock(s->mutex);
        lines.assign(s->log.begin(), s->log.end());
        s->log.clear();
    }
    return list(env, lines);
}

JNIEXPORT void JNICALL AIRPLAY(close)(JNIEnv*, jobject, jlong handle) {
    std::unique_ptr<Session> s(at(handle));
    s->quit = true;
    if (s->thread.joinable()) s->thread.join();
}

} // extern "C"
