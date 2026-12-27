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

import net.sourceforge.servestream.bean.UriBean;

/**
 * Addresses that versions up to 1.0.13 kept in a wrong form. Stations of the list, backups, shortcuts
 * and the station for Bluetooth may still have them, so they are put right wherever they come in.
 *
 * rtsp://host/live was kept as rtsp://host:80/live#host: port 80 instead of 554, and the server once
 * more in the place of what follows a "#". Playing that added a second station, ...#host:80.
 *
 * mms://host/live (mmsh and mmst, too) has no port, which was kept as mms://host:-1/live. Newer
 * Androids take "host:-1" for the name of the server, so each time it was played another station was
 * added, host:-1:-1 and so on. The same "-1" was kept for http when the port was taken out in the
 * editor: http://host:-1/live, which could not be opened at all.
 */
public final class AddressRepair {

	private static final String NO_PORT = ":-1";
	/** What was put in place of a missing port. */
	static final int WRONG_RTSP_PORT = 80;

	private AddressRepair() {
	}

	/** Whether what follows the "#" is only the server of the address once more, with or without user and port. */
	static boolean isServerAgain(String reference, String hostname) {
		if (reference == null || hostname == null || hostname.length() == 0) {
			return false;
		}
		String server = reference.substring(reference.lastIndexOf('@') + 1);
		if (!server.startsWith(hostname)) {
			return false;
		}
		String port = server.substring(hostname.length());
		return port.length() == 0 || port.matches(":[0-9]*");
	}

	/** A server's name without the ":-1" that stood for "no port". */
	static String withoutNoPort(String hostname) {
		while (hostname != null && hostname.endsWith(NO_PORT)) {
			hostname = hostname.substring(0, hostname.length() - NO_PORT.length());
		}
		return hostname;
	}

	/** An address without the ":-1" that stood for "no port". */
	static String addressWithoutNoPort(String address) {
		int from = address.indexOf("://");
		if (from < 0) {
			return address;
		}
		int to = from + 3;
		while (to < address.length() && "/?#".indexOf(address.charAt(to)) < 0) {
			to++;
		}
		return withoutNoPort(address.substring(0, to)) + address.substring(to);
	}

	/**
	 * Puts a station right that an older version kept in a wrong form.
	 *
	 * @return whether there was something to put right
	 */
	public static boolean repair(UriBean station) {
		String protocol = station.getProtocol();
		String name = station.getNickname();
		AbsTransport kind = TransportFactory.getTransport(protocol);

		if (kind != null && kind.usesNetwork() && station.getPort() < 0 && kind.getDefaultPort() > 0) {
			// the port was taken out in the editor
			station.setPort(kind.getDefaultPort());
			repair(station);
			return true;
		}

		if (RTSP.getProtocolName().equals(protocol)) {
			if (!isServerAgain(station.getReference(), station.getHostname())) {
				return false;
			}
			station.setReference(null);
			if (station.getPort() == WRONG_RTSP_PORT) {
				station.setPort(RTSP.DEFAULT_PORT);
			}
			if (name != null && name.startsWith(protocol + "://")) {
				// nobody gave it a name: it is shown by its address
				String shown = RTSP.getName(name);
				if (shown != null) {
					station.setNickname(shown);
				}
			}
			return true;
		}

		if (MMS.getProtocolName().equals(protocol) || MMSH.getProtocolName().equals(protocol)
				|| MMST.getProtocolName().equals(protocol)) {
			String hostname = withoutNoPort(station.getHostname());
			String shown = name != null && name.startsWith(protocol + "://") ? addressWithoutNoPort(name) : name;
			boolean changed = false;
			if (hostname != null && !hostname.equals(station.getHostname())) {
				station.setHostname(hostname);
				changed = true;
			}
			if (shown != null && !shown.equals(name)) {
				station.setNickname(shown);
				changed = true;
			}
			return changed;
		}
		return false;
	}
}
