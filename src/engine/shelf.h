#pragma once
/*
 * Packets of a station in the order they came, for as long as they are wanted:
 * a few seconds, or half an hour for a time shift.
 *
 * Half an hour is seventy thousand packets. FFmpeg would keep each in four
 * pieces of memory and nearly double the size; here they lie one behind the
 * other in large blocks.
 */
#include <cstddef>
#include <cstdint>
#include <deque>
#include <memory>
#include <string>
#include <vector>

namespace ss {

struct Format;

class Shelf {
public:
    struct Entry {
        int64_t at = 0;       /* where in the stream it belongs, in microseconds */
        int32_t length = 0;
        uint32_t size = 0;
        const uint8_t *data = nullptr;
        bool follows = true;  /* false: something is missing before it */
        std::shared_ptr<const Format> format;
        std::shared_ptr<const std::string> title;
    };

    /* Copies the data. */
    void push(const uint8_t *data, size_t size, Entry entry);
    void pop_front();
    void clear();

    size_t count() const { return entries_.size(); }
    bool empty() const { return entries_.empty(); }
    Entry &operator[](size_t i) { return entries_[i]; }
    const Entry &operator[](size_t i) const { return entries_[i]; }
    const Entry &back() const { return entries_.back(); }

    /* Memory in use, with what the blocks have left over. */
    int64_t bytes() const { return bytes_; }

    /* The last entry that begins at this time or before it; 0 when all begin later. */
    size_t find(int64_t at) const;

private:
    struct Block {
        std::unique_ptr<uint8_t[]> data;
        size_t size = 0, used = 0;
        size_t entries = 0;
    };
    static constexpr size_t BLOCK = 128 * 1024;

    std::deque<Entry> entries_;
    std::deque<Block> blocks_;
    Block spare_; /* the one that was freed last: a broadcast takes and frees them in turn */
    int64_t bytes_ = 0;
};

} // namespace ss
