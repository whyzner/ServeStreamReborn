/*
 * ServeStream: A HTTP stream browser/player for Android
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.sourceforge.servestream.transport;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;

import android.net.Uri;

/**
 * An address as it was typed, with the user name and the password taken out: those may have
 * anything in them ("@", ":", "%"), and what Android has to read addresses stumbles over it,
 * each version in its own way.
 */
public final class Address {
	/** The address without user name and password, otherwise as it was. */
	public final String plain;
	/** Both or neither (null). */
	public final String username;
	public final String password;

	public Address(String typed) {
		int from = typed.indexOf("://");
		int at = -1;
		if (from > 0) {
			from += 3;
			int end = from;
			while (end < typed.length() && "/?#".indexOf(typed.charAt(end)) < 0) {
				end++;
			}
			at = typed.substring(from, end).lastIndexOf('@');
		}
		if (at < 0) {
			plain = typed;
			username = null;
			password = null;
			return;
		}
		String who = typed.substring(from, from + at);
		int colon = who.indexOf(':');
		plain = typed.substring(0, from) + typed.substring(from + at + 1);
		// (a name without a password is left out, as ever)
		username = colon < 0 ? null : decode(who.substring(0, colon));
		password = colon < 0 ? null : decode(who.substring(colon + 1));
	}

	/** As in the plain address, but a stray "%" and a "+" stay what they are. */
	private static String decode(String s) {
		try {
			return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
		} catch (UnsupportedEncodingException e) {
			return s;
		} catch (IllegalArgumentException e) {
			return s;
		}
	}

	/** User name and password as they may stand in an address: "name:password@", or nothing. */
	public static String credentials(String username, String password) {
		return username == null || password == null ? "" : Uri.encode(username) + ":" + Uri.encode(password) + "@";
	}

	String credentials() {
		return credentials(username, password);
	}

	/** An address with user name and password in it. */
	public static String with(String plain, String username, String password) {
		int from = plain.indexOf("://");
		return from < 0 ? plain : plain.substring(0, from + 3) + credentials(username, password) + plain.substring(from + 3);
	}

	/**
	 * The server and the port in an address that has neither user name nor password, the same on every
	 * Android ([::1] was "[" before Android 10).
	 *
	 * @return the server, and the port or null when there is none; null when there is no server, or the
	 *         port is no number
	 */
	static String[] server(Uri uri) {
		String authority = uri.getAuthority();
		if (authority == null || authority.length() == 0) {
			return null;
		}
		int end = authority.charAt(0) == '[' ? authority.indexOf(']') + 1 : authority.indexOf(':');
		if (end == 0) {
			return null; // "[" without "]", or a port without a server
		}
		if (end < 0) {
			end = authority.length();
		}
		String port = authority.substring(end);
		if (port.length() == 0 || port.equals(":")) {
			return new String[] {authority.substring(0, end), null};
		}
		if (!port.matches(":[0-9]{1,5}") || Integer.parseInt(port.substring(1)) > 65535) {
			return null;
		}
		return new String[] {authority.substring(0, end), port.substring(1)};
	}
}
