// SPDX-License-Identifier: GPL-3.0-or-later
//! Calls the vendored qingjian router directly. Input stays in this process; no socket, no server
//! daemon, and no Android-specific code in the engine.
#include "connection.h"
#include "qingjian_bridge.h"
#include <fcitx-utils/log.h>
#include <fcitx-utils/standardpaths.h>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <stdexcept>

namespace {
std::string env(const char *name, const char *fallback = "") {
    const auto *value = std::getenv(name);
    return value && *value ? value : fallback;
}
}

namespace qingjian {
Connection::~Connection() {
    if (preloaded_.valid()) {
        try {
            if (auto *handle = preloaded_.get()) qingjian_bridge_destroy(handle);
        } catch (const std::exception &error) {
            FCITX_WARN() << "Qingjian bridge preload error: " << error.what();
        }
    }
    close();
}

std::string Connection::config() const {
    namespace fs = std::filesystem;
    const auto &paths = fcitx::StandardPaths::global();
    auto resources = env("QINGJIAN_RESOURCES");
    if (resources.empty()) {
        auto located = paths.locate(fcitx::StandardPathsType::Data, "qingjian/dict.qj");
        if (located.empty()) located = paths.locate(fcitx::StandardPathsType::Data, "qingjian/dict.tsv");
        if (!located.empty()) resources = located.parent_path().string();
    }
    auto dict = env("QINGJIAN_DICT");
    if (dict.empty() && !resources.empty()) {
        for (const auto *name : {"dict.qj", "dict.tsv"}) {
            const auto candidate = fs::path(resources) / name;
            if (fs::is_regular_file(candidate)) {
                dict = candidate.string();
                break;
            }
        }
    }
    auto user = env("QINGJIAN_USER_DIR");
    if (user.empty()) user = (paths.userDirectory(fcitx::StandardPathsType::Data) / "qingjian").string();
    if (dict.empty() || user.empty())
        throw std::runtime_error("qingjian dictionary or user directory is missing");

    nlohmann::json model = {
        {"enabled", false},
        {"name", "tongbian"},
        {"zhiyi_model", "zhiyi"},
        {"zhiyi_tier", "balanced"},
    };
    std::string scheme = env("QINGJIAN_SCHEME", "pinyin");
    const auto config_file = fs::path(user) / "model.json";
    if (fs::is_regular_file(config_file)) {
        std::ifstream stream(config_file);
        if (stream) {
            try {
                nlohmann::json saved;
                stream >> saved;
                if (saved.is_object()) {
                    if (const auto found = saved.find("scheme");
                        found != saved.end() && found->is_string())
                        scheme = found->get<std::string>();
                    saved.erase("scheme");
                    model = saved;
                }
            } catch (const std::exception &) {
                FCITX_WARN() << "Qingjian model.json is not valid JSON; keeping the model disabled";
                model = {{"enabled", false}};
            }
        }
    }
    if (const auto selected = env("QINGJIAN_MODEL"); !selected.empty()) {
        model["enabled"] = selected == "tongbian" || selected == "zhiyi";
        model["name"] = selected == "zhiyi" ? "zhiyi" : "tongbian";
    }
    if (const auto tier = env("QINGJIAN_ZHIYI_TIER"); !tier.empty()) model["zhiyi_tier"] = tier;
    if (const auto version = env("QINGJIAN_ZHIYI_MODEL"); !version.empty()) model["zhiyi_model"] = version;

    nlohmann::json value = {
        {"dict", dict},
        {"user", user},
        {"bundled_root", resources.empty() ? nlohmann::json(nullptr) : nlohmann::json(resources)},
        {"model", model},
        {"scheme", scheme},
    };
    return value.dump();
}

void Connection::preload() {
    if (handle_ || preloaded_.valid()) return;
    preloaded_ = std::async(std::launch::async, [this] { return build(); });
}

QjHandle *Connection::build() {
    try {
        const auto value = config();
        auto *handle = qingjian_bridge_new(value.c_str());
        if (!handle) FCITX_WARN() << "Qingjian bridge failed to start; config=" << value;
        return handle;
    } catch (const std::exception &error) {
        FCITX_WARN() << "Qingjian bridge configuration error: " << error.what();
        return nullptr;
    }
}

bool Connection::open() {
    if (handle_) return true;
    try {
        if (preloaded_.valid()) {
            handle_ = preloaded_.get();
        } else {
            handle_ = build();
        }
        if (!handle_) return false;
        FCITX_INFO() << "Qingjian in-process bridge started";
        return true;
    } catch (const std::exception &error) {
        FCITX_WARN() << "Qingjian bridge open error: " << error.what();
        return false;
    }
}

bool Connection::send(const nlohmann::json &message, nlohmann::json *response) {
    if (!handle_) return false;
    const auto request = message.dump();
    char *reply = qingjian_bridge_request(handle_, request.c_str());
    if (!reply) return false;
    bool ok = true;
    if (response) {
        try {
            *response = nlohmann::json::parse(reply);
        } catch (const std::exception &) {
            ok = false;
        }
    }
    qingjian_bridge_free_string(reply);
    return ok;
}

void Connection::tick() {
    if (handle_) qingjian_bridge_tick(handle_);
}

void Connection::close() {
    if (handle_) {
        qingjian_bridge_destroy(handle_);
        handle_ = nullptr;
    }
}
}
