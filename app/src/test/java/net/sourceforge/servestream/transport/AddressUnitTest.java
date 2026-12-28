package net.sourceforge.servestream.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Addresses: user name and password taken out of what was typed, and the marks of the mistakes of older versions. */
public class AddressUnitTest {
    private static void check(String typed, String plain, String username, String password) {
        Address a = new Address(typed);
        assertEquals(typed, plain, a.plain);
        assertEquals(typed, username, a.username);
        assertEquals(typed, password, a.password);
    }

    @Test
    public void userNameAndPasswordAreTakenOut() {
        check("http://a.example/live", "http://a.example/live", null, null);
        check("http://me:pw@a.example:8000/live?x=y#z", "http://a.example:8000/live?x=y#z", "me", "pw");
        check("http://me:p%40w:x@a.example", "http://a.example", "me", "p@w:x");
        check("http://m%40e:50%25@a.example/", "http://a.example/", "m@e", "50%");
        // typed as it is, without %xx
        check("http://me:p@w@a.example/x", "http://a.example/x", "me", "p@w");
        check("http://me:50%@a.example/x", "http://a.example/x", "me", "50%");
        check("http://me:a+b@a.example/x", "http://a.example/x", "me", "a+b");
        check("http://me:@a.example/x", "http://a.example/x", "me", "");
        // a name alone is left out, as ever
        check("http://me@a.example/x", "http://a.example/x", null, null);
        // an "@" that is not before the server
        check("http://a.example/a@b:c", "http://a.example/a@b:c", null, null);
        check("http://a.example?mail=a:b@c", "http://a.example?mail=a:b@c", null, null);
        check("http:abc@d", "http:abc@d", null, null);
        check("", "", null, null);
        check("://a:b@c", "://a:b@c", null, null);
    }

    @Test
    public void serverInThePlaceOfTheReference() {
        assertTrue(AddressRepair.isServerAgain("a.example", "a.example"));
        assertTrue(AddressRepair.isServerAgain("a.example:80", "a.example"));
        assertTrue(AddressRepair.isServerAgain("a.example:", "a.example"));
        assertTrue(AddressRepair.isServerAgain("me:p@w@a.example:554", "a.example"));
        assertFalse(AddressRepair.isServerAgain("a.example.com", "a.example"));
        assertFalse(AddressRepair.isServerAgain("a.example:x", "a.example"));
        assertFalse(AddressRepair.isServerAgain("part", "a.example"));
        assertFalse(AddressRepair.isServerAgain(null, "a.example"));
        assertFalse(AddressRepair.isServerAgain("a.example", null));
        assertFalse(AddressRepair.isServerAgain("", ""));
    }

    @Test
    public void noPortIsTakenOut() {
        assertEquals("a.example", AddressRepair.withoutNoPort("a.example:-1:-1"));
        assertEquals("a.example:1", AddressRepair.withoutNoPort("a.example:1"));
        assertNull(AddressRepair.withoutNoPort(null));
        assertEquals("mms://a.example/live?x=:-1", AddressRepair.addressWithoutNoPort("mms://a.example:-1/live?x=:-1"));
        assertEquals("mms://a.example", AddressRepair.addressWithoutNoPort("mms://a.example:-1:-1"));
        assertEquals("mms://a.example?x", AddressRepair.addressWithoutNoPort("mms://a.example:-1?x"));
        assertEquals("abc:-1", AddressRepair.addressWithoutNoPort("abc:-1"));
    }
}
