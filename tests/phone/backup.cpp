/* backup <backup of the phone> <backup we make of it> <what is kept on disk>: for the test against the app's own code */
#include "../../src/app/stations.h"
#include <cstdio>
#include <fstream>
#include <map>
#include <sstream>
struct Kept : Pictures {
    std::map<int, std::string> all;
    bool read(int id, std::string &b) override { if (!all.count(id)) return false; b = all[id]; return true; }
    bool write(int id, const std::string &b) override { all[id] = b; return true; }
    void remove(int id) override { all.erase(id); }
};
int main(int argc, char **argv)
{
    if (argc < 4) return 2;
    std::ifstream f(argv[1], std::ios::binary); std::stringstream t; t << f.rdbuf();
    Kept kept; Stations s(kept); Stations::Counts c; std::string why;
    if (!s.restore(t.str(), c, &why)) { printf("%s\n", why.c_str()); return 1; }
    printf("%d of %d stations, %d of %d pictures\n", c.stations, c.in_file, c.pictures, c.pictures_in_file);
    for (auto &x : s.all()) printf("  %s\t%s\n", x.name.c_str(), x.address.c_str());
    std::ofstream(argv[2], std::ios::binary) << s.backup(c);
    std::ofstream(argv[3], std::ios::binary) << s.write();
    return 0;
}
