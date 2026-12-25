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

package net.sourceforge.servestream.recorder;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

import android.annotation.TargetApi;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.database.Cursor;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.preference.PreferenceManager;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Log;

import net.sourceforge.servestream.preference.PreferenceConstants;

/**
 * Recordings on a USB drive (OTG). Android keeps such drives away from apps:
 * they are not in the media store and have no path an app may use. The one way
 * in is the system's folder picker. The user picks the drive there once, and
 * Android remembers the permission for that drive.
 */
public final class UsbStorage {
    private static final String TAG = "UsbStorage";
    private static final String AUTHORITY = "com.android.externalstorage.documents";

    private UsbStorage() {
    }

    /** True while a USB drive is plugged in (whether or not the user has allowed its use). */
    public static boolean isPresent(Context context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                return volume(context) != null;
            }
            return hasMassStorageDevice(context);
        } catch (RuntimeException e) {
            Log.w(TAG, "could not look for a USB drive", e);
            return false;
        }
    }

    /**
     * The mounted removable volume that apps cannot see. SD cards are visible to
     * apps, USB drives are not; a drive that a maker shows to apps all the same is
     * told by its name.
     */
    @TargetApi(Build.VERSION_CODES.N)
    private static StorageVolume volume(Context context) {
        StorageManager storage = (StorageManager) context.getSystemService(Context.STORAGE_SERVICE);
        if (storage == null) {
            return null;
        }
        for (StorageVolume v : storage.getStorageVolumes()) {
            String state = v.getState();
            if (v.isPrimary() || !v.isRemovable() || v.getUuid() == null
                    || !Environment.MEDIA_MOUNTED.equals(state)) {
                continue;
            }
            if (saysUsb(context, v) || !visibleToApps(context, v.getUuid())) {
                return v;
            }
        }
        return null;
    }

    @TargetApi(Build.VERSION_CODES.N)
    private static boolean saysUsb(Context context, StorageVolume v) {
        String description = v.getDescription(context);
        return description != null && description.toLowerCase(Locale.ROOT).contains("usb");
    }

    private static boolean visibleToApps(Context context, String uuid) {
        File[] folders = context.getExternalFilesDirs(null);
        for (int i = 0; folders != null && i < folders.length; i++) {
            if (folders[i] != null && folders[i].getAbsolutePath().toLowerCase(Locale.ROOT)
                    .contains("/" + uuid.toLowerCase(Locale.ROOT) + "/")) {
                return true;
            }
        }
        return false;
    }

    /** True for a folder of a drive that calls itself USB: such a drive is not an SD card. */
    static boolean isUsbPath(Context context, File folder) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || folder == null) {
            return false;
        }
        StorageManager storage = (StorageManager) context.getSystemService(Context.STORAGE_SERVICE);
        StorageVolume v = storage == null ? null : storage.getStorageVolume(folder);
        return v != null && v.isRemovable() && saysUsb(context, v);
    }

    /** Android 5 - 6 cannot list volumes: look for a plugged-in mass storage device. */
    private static boolean hasMassStorageDevice(Context context) {
        UsbManager usb = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usb == null || usb.getDeviceList() == null) {
            return false;
        }
        for (UsbDevice device : usb.getDeviceList().values()) {
            for (int i = 0; i < device.getInterfaceCount(); i++) {
                if (device.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_MASS_STORAGE) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Opens the system's folder picker, at the drive where Android can do that. */
    public static Intent pickerIntent(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            StorageVolume v = volume(context);
            if (v != null) {
                return v.createOpenDocumentTreeIntent();
            }
        }
        return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
    }

    /** Keeps the folder that was picked. False when it is not on the USB drive. */
    public static boolean accept(Context context, Uri tree) {
        try {
            if (tree == null || !isOnPresentDrive(context, tree)) {
                return false;
            }
            context.getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                    .putString(PreferenceConstants.RECORDING_USB_TREE, tree.toString()).apply();
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "could not keep the USB folder", e);
            return false;
        }
    }

    /** True when the drive that is plugged in now may be used. */
    public static boolean isReady(Context context) {
        return tree(context) != null;
    }

    private static boolean isOnPresentDrive(Context context, Uri tree) {
        if (!AUTHORITY.equals(tree.getAuthority())) {
            return false;
        }
        String id = DocumentsContract.getTreeDocumentId(tree);
        int colon = id == null ? -1 : id.indexOf(':');
        if (colon <= 0) {
            return false;
        }
        String drive = id.substring(0, colon);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            StorageVolume v = volume(context);
            return v != null && drive.equalsIgnoreCase(v.getUuid());
        }
        return !"primary".equalsIgnoreCase(drive) && !"home".equalsIgnoreCase(drive)
                && hasMassStorageDevice(context);
    }

    /** The folder the user picked, when its drive is plugged in and the permission still stands; else null. */
    private static Uri tree(Context context) {
        try {
            String saved = PreferenceManager.getDefaultSharedPreferences(context)
                    .getString(PreferenceConstants.RECORDING_USB_TREE, null);
            if (saved == null) {
                return null;
            }
            Uri tree = Uri.parse(saved);
            for (UriPermission p : context.getContentResolver().getPersistedUriPermissions()) {
                if (p.isWritePermission() && p.isReadPermission() && tree.equals(p.getUri())) {
                    return isOnPresentDrive(context, tree) ? tree : null;
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "could not check the USB folder", e);
        }
        return null;
    }

    /** The ServeStream folder in the picked folder, or the picked folder when that is its name; null if missing. */
    private static Uri folder(ContentResolver resolver, Uri tree, boolean create) throws IOException {
        String root = DocumentsContract.getTreeDocumentId(tree);
        Uri rootDocument = DocumentsContract.buildDocumentUriUsingTree(tree, root);
        if (root.endsWith(":" + RecordingStore.FOLDER) || root.endsWith("/" + RecordingStore.FOLDER)) {
            return rootDocument;
        }
        Cursor cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, root),
                new String[] { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                        Document.COLUMN_MIME_TYPE }, null, null, null);
        if (cursor != null) {
            try {
                while (cursor.moveToNext()) {
                    if (Document.MIME_TYPE_DIR.equals(cursor.getString(2))
                            && RecordingStore.FOLDER.equalsIgnoreCase(cursor.getString(1))) {
                        return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
                    }
                }
            } finally {
                cursor.close();
            }
        }
        return create ? DocumentsContract.createDocument(resolver, rootDocument, Document.MIME_TYPE_DIR,
                RecordingStore.FOLDER) : null;
    }

    /** Fills in the uri and the descriptor of a new file on the drive. */
    static void create(Context context, RecordingStore.Target target) throws IOException {
        Uri tree = tree(context);
        if (tree == null) {
            throw new IOException("no USB drive that may be used");
        }
        ContentResolver resolver = context.getContentResolver();
        Uri folder = folder(resolver, tree, true);
        if (folder == null) {
            throw new IOException("could not create the folder on the USB drive");
        }
        // a neutral type: with an audio type Android may add a second extension to the name
        target.uri = DocumentsContract.createDocument(resolver, folder, "application/octet-stream", target.name);
        if (target.uri == null) {
            throw new IOException("could not create " + target.name + " on the USB drive");
        }
        target.descriptor = resolver.openFileDescriptor(target.uri, "rw");
        if (target.descriptor == null) {
            throw new IOException("could not open " + target.name + " on the USB drive");
        }
    }

    static boolean delete(Context context, Uri document) {
        try {
            return DocumentsContract.deleteDocument(context.getContentResolver(), document);
        } catch (FileNotFoundException e) {
            return false;
        }
    }

    static void list(Context context, List<RecordingStore.Recording> out) {
        Uri tree = tree(context);
        if (tree == null) {
            return;
        }
        Cursor cursor = null;
        try {
            Uri folder = folder(context.getContentResolver(), tree, false);
            if (folder == null) {
                return;
            }
            cursor = context.getContentResolver().query(
                    DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(folder)),
                    new String[] { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED }, null, null, null);
            while (cursor != null && cursor.moveToNext()) {
                String name = cursor.getString(1);
                if (!RecordingStore.isRecordingName(name)) {
                    continue;
                }
                RecordingStore.Recording r = new RecordingStore.Recording();
                r.name = name;
                r.uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
                r.size = cursor.getLong(2);
                r.modified = cursor.getLong(3);
                r.storage = RecordingStore.USB;
                out.add(r);
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "could not list the recordings on the USB drive", e);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }
}
