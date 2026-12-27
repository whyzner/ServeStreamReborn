#include "shelf.h"

#include <algorithm>
#include <cstring>

namespace ss {

void Shelf::push(const uint8_t *data, size_t size, Entry entry)
{
    if (blocks_.empty() || blocks_.back().size - blocks_.back().used < size) {
        Block b;
        if (spare_.size >= size) {
            b = std::move(spare_);
            spare_ = Block();
        } else {
            b.size = std::max(BLOCK, size);
            b.data.reset(new uint8_t[b.size]);
        }
        b.used = b.entries = 0;
        bytes_ += (int64_t) b.size;
        blocks_.push_back(std::move(b));
    }
    Block &b = blocks_.back();
    memcpy(b.data.get() + b.used, data, size);
    entry.data = b.data.get() + b.used;
    entry.size = (uint32_t) size;
    b.used += size;
    b.entries++;
    entries_.push_back(std::move(entry));
}

void Shelf::pop_front()
{
    entries_.pop_front();
    Block &b = blocks_.front();
    if (--b.entries == 0 && (blocks_.size() > 1 || entries_.empty())) {
        bytes_ -= (int64_t) b.size;
        if (b.size == BLOCK) {
            spare_ = std::move(b);
        }
        blocks_.pop_front();
    }
}

void Shelf::clear()
{
    entries_.clear();
    blocks_.clear();
    spare_ = Block();
    bytes_ = 0;
}

size_t Shelf::find(int64_t at) const
{
    auto it = std::upper_bound(entries_.begin(), entries_.end(), at, [](int64_t t, const Entry &e) { return t < e.at; });
    return it == entries_.begin() ? 0 : (size_t) (it - entries_.begin()) - 1;
}

} // namespace ss
