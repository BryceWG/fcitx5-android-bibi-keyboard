// SPDX-License-Identifier: GPL-3.0-or-later
//! In-process JSON transport to the vendored qingjian router.
#pragma once
#include <nlohmann/json.hpp>
#include <future>
#include <string>

struct QjHandle;

namespace qingjian {
class Connection {
public:
    Connection() = default;
    Connection(const Connection &) = delete;
    Connection &operator=(const Connection &) = delete;
    ~Connection();

    /// Start loading the Rust engine off the event thread so the first key does not assemble
    /// the dictionary and language model synchronously.
    void preload();
    bool open();
    bool send(const nlohmann::json &message, nlohmann::json *response = nullptr);
    /// Advance model loading / rescoring / learning timers.
    void tick();
    bool connected() const { return handle_ != nullptr; }
    /// Kept for the Linux plugin's watcher API; an in-process bridge has no socket descriptor.
    int fd() const { return -1; }
    void close();

private:
    std::string config() const;
    QjHandle *build();
    QjHandle *handle_ = nullptr;
    std::future<QjHandle *> preloaded_;
};
}
