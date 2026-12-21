//! In-process JSON transport to the vendored qingjian router.
#pragma once
#include <nlohmann/json.hpp>
#include <atomic>
#include <chrono>
#include <string>

struct QjHandle;

namespace qingjian {
class Connection {
public:
    Connection() = default;
    /// Accepted for the ported async helper; the Android addon does not use it.
    explicit Connection(std::chrono::milliseconds,
                        const std::atomic<bool> * = nullptr) {}
    Connection(const Connection &) = delete;
    Connection &operator=(const Connection &) = delete;
    ~Connection();

    bool open();
    bool send(const nlohmann::json &message, nlohmann::json *response = nullptr);
    bool connected() const { return handle_ != nullptr; }
    /// Kept for the Linux plugin's watcher API; an in-process bridge has no socket descriptor.
    int fd() const { return -1; }
    void close();

private:
    std::string config() const;
    QjHandle *handle_ = nullptr;
};
}
