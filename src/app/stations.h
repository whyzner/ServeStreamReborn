#pragma once
/*
 * The stations of the listener: the list, what is kept of it on disk, and the backup
 * that goes to the phone and comes from there.
 *
 * Nothing here knows of Windows: the tests run on Linux.
 */
#include <cstdint>
#include <string>
#include <vector>

struct Station {
    int id = 0;              /* names its picture; no number is given twice */
    std::string name;
    std::string address;     /* as the engine takes it, see tidy_address() */
    bool favorite = false;
    int64_t played = 0;      /* when it was played last, in seconds since 1970; 0: never */
    bool picture = false;
};

/* The pictures, by the number of their station. */
class Pictures {
public:
    virtual ~Pictures() = default;
    virtual bool read(int id, std::string &bytes) = 0;
    virtual bool write(int id, const std::string &bytes) = 0; /* false, too, when this is no picture */
    virtual void remove(int id) = 0;
};

class Stations {
public:
    explicit Stations(Pictures &pictures) : pictures_(pictures) {}

    const std::vector<Station> &all() const { return all_; }
    size_t size() const { return all_.size(); }

    enum Which { Everything, Favorites, Recent }; /* Recent: the one played last first */

    /* The places in the list of those that are asked for, and have this in their name or address. */
    std::vector<int> which(Which w, const std::string &search = "") const;

    int find(const std::string &address) const; /* the same broadcast, also when it is written another way; -1 */
    int with_id(int id) const;

    /* At the end of the list. When it is there already: where, and nothing changes. */
    int add(const std::string &name, const std::string &address, bool *is_new = nullptr);
    bool change(int at, const std::string &name, const std::string &address);
    void remove(int at);
    void move(int from, int to); /* to: its place afterwards */
    void favor(int at, bool yes);
    void was_played(int at, int64_t now);
    bool give_picture(int at, const std::string &bytes);
    void take_picture(int at);

    /* What is kept on disk. The pictures lie beside it. */
    std::string write() const;
    bool read(const std::string &text, std::string *why = nullptr);

    struct Counts {
        int stations = 0, pictures = 0;
        int in_file = 0, pictures_in_file = 0;
    };

    /* The file that the Android app writes and reads: "backup.json" with the pictures in it. */
    std::string backup(Counts &counts);

    /*
     * Adds what is missing here. Of a station that is here already the star is taken over, and
     * the picture if it has none. False, and nothing has changed, when this is no backup.
     */
    bool restore(const std::string &text, Counts &counts, std::string *why = nullptr);

private:
    Pictures &pictures_;
    std::vector<Station> all_;
    int next_ = 1;
};

/* ---- addresses, in the parts that the phone keeps ---- */

struct Parts {
    std::string protocol, user, password, host, path, query, reference;
    bool has_user = false, has_query = false, has_reference = false;
    int port = -1;
};

/* The letters are as on the phone: %20 is a space here. */
Parts parts_of(const std::string &address);
std::string address_of(const Parts &parts);
bool same_address(const std::string &a, const std::string &b);

/* What a station without a name is called: its server. */
std::string server_of(const std::string &address);
