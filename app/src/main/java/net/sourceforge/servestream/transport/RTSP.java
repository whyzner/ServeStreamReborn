/*
 * ServeStream: A HTTP stream browser/player for Android
 * Copyright 2012 William Seemann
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

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.Map;

import net.sourceforge.servestream.bean.UriBean;
import net.sourceforge.servestream.database.StreamDatabase;
import net.sourceforge.servestream.utils.Utils;

import android.net.Uri;
import android.webkit.MimeTypeMap;

public class RTSP extends AbsTransport {

	private static final String PROTOCOL = "rtsp";
	static final int DEFAULT_PORT = 554;
	
	public RTSP() {
		super();
	}
	
	public RTSP(UriBean uri) {
		super(uri);
	}
	
	public static String getProtocolName() {
		return PROTOCOL;
	}

	protected String getPrivateProtocolName() {
		return PROTOCOL;
	}
	
	/**
	 * Encode the current transport into a URI that can be passed via intent calls.
	 * @return URI to host
	 */
	public static Uri getUri(String input) {
		return getUri(input, false);
	}
	
	/** What a station is called that was given no name: its address without user and password. */
	static String getName(String input) {
		Uri uri = getUri(input, true);
		return uri == null ? null : uri.toString();
	}
	
	/**
	 * Encode the current transport into a URI that can be passed via intent calls.
	 * @return URI to host
	 */
	private static Uri getUri(String input, boolean scrubUri) {
		if (input == null) {
			return null;
		}
		
		Address address = new Address(input);
		
		try {
			input = URLDecoder.decode(address.plain, "UTF-8");
		} catch (UnsupportedEncodingException e1) {
			return null;
		} catch (IllegalArgumentException e) {
			// a stray "%" (e.g. ".../100%"): keep the address as typed
		}
		
		Uri uri = Uri.parse(input);
		
		String [] server = Address.server(uri);
		
		if (server == null) {
			// no server in it ("rtsp:abc", "rtsp:///x"), or no such port: nothing that could be opened
			return null;
		}
		
		String port = server[1] != null ? server[1] : String.valueOf(DEFAULT_PORT);
		
		String reference = uri.getFragment();
		
		if (AddressRepair.isServerAgain(reference, server[0])) {
			reference = null;
			if (port.equals(String.valueOf(AddressRepair.WRONG_RTSP_PORT))) {
				port = String.valueOf(DEFAULT_PORT);
			}
		}
		
		StringBuilder sb = new StringBuilder();

		sb.append(PROTOCOL)
			.append("://");
		
		if (!scrubUri) {
			sb.append(address.credentials());
		}
		
		sb.append(server[0])
			.append(":")
			.append(port);
		
		sb.append(uri.getPath());
		
		if (uri.getQuery() != null) {
		    sb.append("?")
				.append(uri.getQuery());
		}
		
		if (reference != null) {
		    sb.append("#")
				.append(reference);
		}
		
		Uri uri2 = Uri.parse(sb.toString());

		return uri2;
	}
	
	@Override
	public void connect() throws IOException {
	}

	@Override
	public void close() {
	}

	@Override
	public boolean exists() {
		return true;
	}
	
	@Override
	public boolean isConnected() {
		return false;
	}

	@Override
	public int getDefaultPort() {
		return DEFAULT_PORT;
	}

	@Override
	public void getSelectionArgs(Uri uri, Map<String, String> selection) {
		selection.put(StreamDatabase.FIELD_STREAM_PROTOCOL, PROTOCOL);
		
		UriBean server = new UriBean();
		setServer(server, uri);
		selection.put(StreamDatabase.FIELD_STREAM_USERNAME, server.getUsername());
		selection.put(StreamDatabase.FIELD_STREAM_PASSWORD, server.getPassword());
		selection.put(StreamDatabase.FIELD_STREAM_HOSTNAME, server.getHostname());
		selection.put(StreamDatabase.FIELD_STREAM_PORT, Integer.toString(server.getPort()));
		
		if (uri.getPath() != null) {
			selection.put(StreamDatabase.FIELD_STREAM_PATH, uri.getPath());
		}
		selection.put(StreamDatabase.FIELD_STREAM_QUERY, uri.getQuery());
		selection.put(StreamDatabase.FIELD_STREAM_REFERENCE, uri.getFragment());		
	}

	@Override
	public UriBean createUri(Uri uri) {
		UriBean host = new UriBean();

		host.setProtocol(PROTOCOL);

		setServer(host, uri);

		host.setPath(uri.getPath());
		host.setQuery(uri.getQuery());
		host.setReference(uri.getFragment());

		String nickname = getName(uri.toString());
		host.setNickname(nickname != null ? nickname : uri.toString());

		return host;
	}

	@Override
	public String getContentType() {
		String extension = Utils.getExtension(uri.getUri().toString());
		
		String mimeType = (MimeTypeMap.getSingleton()).getMimeTypeFromExtension(extension);
		
		if (mimeType == null) {
			return "";
		} else {
			return mimeType;
		}
	}
	
	@Override
	public boolean usesNetwork() {
	    return true;
	}
	
	@Override
	public InputStream getConnection() {
		return null;
	}
	
	@Override
	public boolean isPotentialPlaylist() {
		return false;
	}
}
