#pragma once
/* JSON, as far as lists of stations and backups of the phone need it. Text is UTF-8. */
#include <cstdint>
#include <string>
#include <utility>
#include <vector>

namespace json {

class Value {
public:
    enum Kind { Null, Bool, Number, Text, List, Object };

    Value() = default;
    static Value of(bool b);
    static Value of(int64_t n);
    static Value of(int n) { return of((int64_t) n); }
    static Value of(std::string text);
    static Value of(const char *text) { return of(std::string(text)); }
    static Value list();
    static Value object();

    Kind kind() const { return kind_; }
    bool is(Kind k) const { return kind_ == k; }

    /* What it says, also when it is written as another kind ("80" for 80), or else what is given. */
    std::string text(const std::string &otherwise = "") const;
    int64_t number(int64_t otherwise = 0) const;
    bool truth(bool otherwise = false) const;

    /* a list */
    const std::vector<Value> &items() const { return items_; }
    void add(Value v) { items_.push_back(std::move(v)); }

    /* an object: nullptr when there is no such name; of two with the same name the last one counts */
    const Value *find(const std::string &name) const;
    const std::vector<std::string> &names() const { return names_; }
    void set(const std::string &name, Value v);
    std::string take_text(const std::string &name); /* moves it out: for pictures, which are long */

    std::string write(bool in_lines = false) const;

private:
    friend class Reader;
    void write(std::string &to, bool in_lines, int depth) const;

    Kind kind_ = Null;
    bool bool_ = false, whole_ = true;
    int64_t whole_number_ = 0;
    double number_ = 0;
    std::string text_;
    std::vector<Value> items_;       /* of a list, or what the names of an object stand for */
    std::vector<std::string> names_;
};

/* False, and why, when it is not JSON from the first letter to the last. */
bool read(const std::string &text, Value &value, std::string *why = nullptr);

/* As the phone writes pictures: base64. False when it is none; line breaks in it are fine. */
bool from_base64(const std::string &text, std::string &bytes);
std::string to_base64(const std::string &bytes);

/* Every part that is no UTF-8 becomes U+FFFD. */
std::string whole_letters(const std::string &text);

} // namespace json
