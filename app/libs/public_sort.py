#!/usr/bin/env python3
"""jplaylistparser-0.2.5.jar for Android 7 and later: three methods of the JDOM in it are made public.

JDOM's lists have a method sort(Comparator) of their own that is not public. Since Android 7 java.util.List has
one, too, and Android 7 to 14 refuse to load a class whose method of the same name is not public
(IllegalAccessError), so that no ASX and no XSPF playlist could be opened there. Only the "public" bit of the
three methods is set; everything else in the archive stays as it is, byte for byte.

    public_sort.py jplaylistparser-0.2.5.jar jplaylistparser-0.2.5-public-sort.jar
"""
import struct
import sys
import zipfile

CLASSES = ("org/jdom2/ContentList.class", "org/jdom2/ContentList$FilterList.class", "org/jdom2/AttributeList.class")
NAME, KIND = b"sort", b"(Ljava/util/Comparator;)V"
PUBLIC, PRIVATE, PROTECTED = 1, 2, 4


def make_public(code):
    code = bytearray(code)

    def u2(at):
        return struct.unpack_from(">H", code, at)[0]

    def u4(at):
        return struct.unpack_from(">I", code, at)[0]

    assert u4(0) == 0xCAFEBABE
    texts, at, i = {}, 10, 1
    while i < u2(8):                                # the constants: only the texts matter
        tag = code[at]
        if tag == 1:
            texts[i] = bytes(code[at + 3:at + 3 + u2(at + 1)])
            at += 3 + u2(at + 1)
        else:
            at += {3: 5, 4: 5, 5: 9, 6: 9, 7: 3, 8: 3, 9: 5, 10: 5, 11: 5, 12: 5, 15: 4, 16: 3, 18: 5}[tag]
            i += tag in (5, 6)                      # these take two places
        i += 1
    at += 6
    at += 2 + 2 * u2(at)                            # interfaces
    found = 0
    for kind in ("fields", "methods"):
        count, at = u2(at), at + 2
        for _ in range(count):
            flags = u2(at)
            if kind == "methods" and texts[u2(at + 2)] == NAME and texts[u2(at + 4)] == KIND:
                struct.pack_into(">H", code, at, flags & ~(PRIVATE | PROTECTED) | PUBLIC)
                found += 1
            attributes, at = u2(at + 6), at + 8
            for _ in range(attributes):
                at += 6 + u4(at + 2)
    assert found == 1, found
    return bytes(code)


def main(source, target):
    done = []
    with zipfile.ZipFile(source) as old, zipfile.ZipFile(target, "w") as new:
        for entry in old.infolist():
            content = old.read(entry)
            if entry.filename in CLASSES:
                content = make_public(content)
                done.append(entry.filename)
            new.writestr(entry, content, zipfile.ZIP_DEFLATED if content else zipfile.ZIP_STORED)
    assert sorted(done) == sorted(CLASSES), done


main(*sys.argv[1:])
