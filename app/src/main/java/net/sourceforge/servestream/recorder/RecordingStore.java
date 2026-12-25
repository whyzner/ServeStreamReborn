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
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.preference.PreferenceManager;
import android.provider.MediaStore;
import android.util.Log;

import net.sourceforge.servestream.R;
import net.sourceforge.servestream.preference.PreferenceConstants;

/**
 * Where recordings are kept and how they are found again.
 *
 * Android 10 and later: Music/ServeStream on the internal storage or on the
 * SD card, through the media store (no permission needed for our own files).
 * Android 5 - 9: Music/ServeStream on the internal storage (storage
 * permission), and the app's own media folder on the SD card, which is the
 * only place an app may write to there.
 *
 * A USB drive (OTG) goes through the system's folder picker: see UsbStorage.
 */
public final class RecordingStore {
    private static final String TAG = "RecordingStore";

    public static final String INTERNAL = "internal";
    public static final String SD_CARD = "sdcard";
    public static final String USB = "usb";

    /** Folder below Music. */
    public static final String FOLDER = "ServeStream";

    private RecordingStore() {
    }

    /** A recording that is being written. */
    public static final class Target {
        public ParcelFileDescriptor descriptor;
        /** Media store entry (Android 10+) or document on the USB drive, else null. */
        public Uri uri;
        /** The file itself (Android 5 - 9), else null. */
        public File file;
        public String name;
        /** Where it really is: INTERNAL, SD_CARD or USB. */
        public String storage = INTERNAL;
        /** SD_CARD or USB when that was chosen but cannot be used now (saved on the internal storage), else null. */
        public String missing;
    }

    /** A recording in the list. */
    public static final class Recording {
        public String name;        // file name with its extension
        public String path;        // may be null
        public Uri uri;            // media store entry (Android 10+) or USB document, else null
        public long size;
        public long modified;      // milliseconds
        public long durationMs;    // 0 when not known
        public String storage = INTERNAL;

        /** File name without the extension. */
        public String title() {
            int dot = name == null ? -1 : name.lastIndexOf('.');
            return dot > 0 ? name.substring(0, dot) : name;
        }

        /** What the player is given to open. */
        public String playUri() {
            if (USB.equals(storage) && uri != null) {
                return uri.toString();
            }
            // Android 10 does not let an app open its media by path
            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && uri != null) {
                return uri.toString();
            }
            if (path != null) {
                return Uri.fromFile(new File(path)).toString();
            }
            return uri != null ? uri.toString() : null;
        }
    }

    /** The storage that was chosen in the settings, whether or not it is there now. */
    public static String chosen(Context context) {
        String value = PreferenceManager.getDefaultSharedPreferences(context)
                .getString(PreferenceConstants.RECORDING_STORAGE, INTERNAL);
        return SD_CARD.equals(value) || USB.equals(value) ? value : INTERNAL;
    }

    /** The storages that are there now: what the settings offer. */
    public static List<String> available(Context context) {
        List<String> storages = new ArrayList<String>();
        storages.add(INTERNAL);
        if (hasSdCard(context)) {
            storages.add(SD_CARD);
        }
        if (UsbStorage.isPresent(context)) {
            storages.add(USB);
        }
        return storages;
    }

    /** Name of a storage for the user. */
    public static int label(String storage) {
        return SD_CARD.equals(storage) ? R.string.recording_storage_sd
                : USB.equals(storage) ? R.string.recording_storage_usb : R.string.recording_storage_internal;
    }

    /** Why a recording is on the internal storage although something else was chosen. */
    public static int missingMessage(String storage) {
        return USB.equals(storage) ? R.string.recording_no_usb : R.string.recording_no_sd_card;
    }

    public static boolean hasSdCard(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return sdVolume(context) != null;
        }
        return sdFolder(context) != null;
    }

    /** Android 6 - 9: saving to Music on the internal storage needs the storage permission. */
    public static boolean needsPermission(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return false;
        }
        String chosen = chosen(context);
        if (SD_CARD.equals(chosen) && sdFolder(context) != null
                || USB.equals(chosen) && UsbStorage.isReady(context)) {
            return false;
        }
        return context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED;
    }

    private static String sdVolume(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return null;
        }
        try {
            for (String volume : MediaStore.getExternalVolumeNames(context)) {
                if (!MediaStore.VOLUME_EXTERNAL_PRIMARY.equals(volume)
                        && !UsbStorage.isUsbPath(context, new File("/storage/" + volume.toUpperCase(Locale.ROOT)))) {
                    return volume;
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "could not list the storage volumes", e);
        }
        return null;
    }

    /** Android 5 - 9: the app's media folder on a removable card. */
    private static File sdFolder(Context context) {
        try {
            File[] folders = context.getExternalMediaDirs();
            for (int i = 1; folders != null && i < folders.length; i++) {
                if (folders[i] != null && !UsbStorage.isUsbPath(context, folders[i])
                        && Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(folders[i]))) {
                    return folders[i];
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "could not look for an SD card", e);
        }
        return null;
    }

    private static File internalFolder() {
        return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), FOLDER);
    }

    /** The folder as a person would look for it in a file manager. */
    public static String folderName(Context context, String storage) {
        if (USB.equals(storage)) {
            return FOLDER;
        }
        if (SD_CARD.equals(storage) && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return "Android/media/" + context.getPackageName();
        }
        return Environment.DIRECTORY_MUSIC + "/" + FOLDER;
    }

    public static String mimeType(String extension) {
        if ("mp3".equals(extension) || "mp2".equals(extension)) {
            return "audio/mpeg";
        } else if ("aac".equals(extension)) {
            return "audio/aac";
        } else if ("ogg".equals(extension)) {
            return "audio/ogg";
        } else if ("flac".equals(extension)) {
            return "audio/flac";
        }
        return "audio/x-matroska";
    }

    /** A file name made of the station name and the time, without characters file systems refuse. */
    static String fileName(String station, String extension) {
        StringBuilder name = new StringBuilder();
        if (station != null) {
            for (int i = 0; i < station.length() && name.length() < 80; i++) {
                char c = station.charAt(i);
                if (c < 0x20 || c == 0x7f || "\\/:*?\"<>|#%+".indexOf(c) >= 0) {
                    c = ' ';
                }
                if (c == ' ' && (name.length() == 0 || name.charAt(name.length() - 1) == ' ')) {
                    continue;
                }
                name.append(c);
            }
        }
        String base = name.toString().trim();
        while (base.startsWith(".")) {
            base = base.substring(1).trim();
        }
        if (base.length() == 0) {
            base = "ServeStream";
        }
        return base + " " + new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(new Date())
                + "." + extension;
    }

    /** Creates the file a recording is written to. */
    static Target create(Context context, String station, String extension) throws IOException {
        Target target = new Target();
        target.name = fileName(station, extension);
        String chosen = chosen(context);
        if (USB.equals(chosen)) {
            try {
                UsbStorage.create(context, target);
                target.storage = USB;
                return target;
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "could not record to the USB drive", e);
                target.storage = USB;
                discard(context, target);
                target.uri = null;
                target.storage = INTERNAL;
                target.missing = USB;
            }
        }
        boolean sd = SD_CARD.equals(chosen);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            String volume = sd ? sdVolume(context) : null;
            target.missing = sd && volume == null ? SD_CARD : target.missing;
            target.storage = volume != null ? SD_CARD : INTERNAL;
            if (volume == null) {
                volume = MediaStore.VOLUME_EXTERNAL_PRIMARY;
            }
            ContentResolver resolver = context.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, target.name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType(extension));
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + FOLDER);
            try {
                target.uri = resolver.insert(MediaStore.Audio.Media.getContentUri(volume), values);
                if (target.uri == null) {
                    throw new IOException("the media store did not create " + target.name);
                }
                target.descriptor = resolver.openFileDescriptor(target.uri, "rw");
                if (target.descriptor == null) {
                    throw new IOException("the media store did not open " + target.name);
                }
            } catch (RuntimeException e) {
                discard(context, target);
                throw new IOException(e);
            } catch (IOException e) {
                discard(context, target);
                throw e;
            }
            return target;
        }

        File folder = sd ? sdFolder(context) : null;
        target.missing = sd && folder == null ? SD_CARD : target.missing;
        target.storage = folder != null ? SD_CARD : INTERNAL;
        if (folder == null) {
            folder = internalFolder();
        }
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) {
            throw new IOException("could not create " + folder);
        }
        target.file = new File(folder, target.name);
        target.descriptor = ParcelFileDescriptor.open(target.file, ParcelFileDescriptor.MODE_CREATE
                | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_READ_WRITE);
        return target;
    }

    private static void discard(Context context, Target target) {
        closeQuietly(target);
        try {
            if (target.uri != null && USB.equals(target.storage)) {
                UsbStorage.delete(context, target.uri);
            } else if (target.uri != null) {
                context.getContentResolver().delete(target.uri, null, null);
            } else if (target.file != null) {
                target.file.delete();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "could not remove an empty recording", e);
        }
    }

    private static void closeQuietly(Target target) {
        try {
            if (target.descriptor != null) {
                target.descriptor.close();
            }
        } catch (IOException e) {
            // nothing to do
        }
        target.descriptor = null;
    }

    /**
     * Closes the file; keeps it when something was recorded and removes it otherwise.
     *
     * @param waitMs how long to wait for the media store to read the length and size, which the
     *               list of recordings shows; not to be used on the main thread
     */
    static void finish(Context context, Target target, boolean keep, long waitMs) {
        if (!keep) {
            discard(context, target);
            return;
        }
        closeQuietly(target);
        if (USB.equals(target.storage)) {
            return; // the media store does not know USB drives
        }
        // have the length and size picked up by the media store
        try {
            String path = target.file != null ? target.file.getAbsolutePath() : pathOf(context, target.uri);
            if (path != null) {
                final CountDownLatch read = new CountDownLatch(1);
                MediaScannerConnection.scanFile(context.getApplicationContext(), new String[] { path }, null,
                        new MediaScannerConnection.OnScanCompletedListener() {
                            @Override
                            public void onScanCompleted(String scanned, Uri uri) {
                                read.countDown();
                            }
                        });
                if (waitMs > 0 && !read.await(waitMs, TimeUnit.MILLISECONDS)) {
                    Log.w(TAG, "the media store has not read " + target.name + " yet");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            Log.w(TAG, "could not rescan " + target.name, e);
        }
    }

    @SuppressWarnings("deprecation")
    private static String pathOf(Context context, Uri uri) {
        if (uri == null) {
            return null;
        }
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(uri, new String[] { MediaStore.MediaColumns.DATA },
                    null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "could not look up the path of a recording", e);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return null;
    }

    /** Every recording that can be seen, newest first. */
    @SuppressWarnings("deprecation")
    public static List<Recording> list(Context context) {
        List<Recording> recordings = new ArrayList<Recording>();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Cursor cursor = null;
            try {
                cursor = context.getContentResolver().query(
                        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
                        new String[] { MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                                MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE,
                                MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DURATION,
                                MediaStore.MediaColumns.VOLUME_NAME },
                        MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                        new String[] { Environment.DIRECTORY_MUSIC + "/" + FOLDER + "/%" }, null);
                while (cursor != null && cursor.moveToNext()) {
                    Recording r = new Recording();
                    String volume = cursor.getString(6);
                    if (volume == null) {
                        volume = MediaStore.VOLUME_EXTERNAL_PRIMARY;
                    }
                    r.uri = ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(volume), cursor.getLong(0));
                    r.name = cursor.getString(1);
                    r.path = cursor.getString(2);
                    r.size = cursor.getLong(3);
                    r.modified = cursor.getLong(4) * 1000L;
                    r.durationMs = cursor.getLong(5);
                    r.storage = MediaStore.VOLUME_EXTERNAL_PRIMARY.equals(volume) ? INTERNAL : SD_CARD;
                    if (r.name == null && r.path != null) {
                        r.name = new File(r.path).getName();
                    }
                    if (r.name != null) {
                        recordings.add(r);
                    }
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "could not list the recordings", e);
            } finally {
                if (cursor != null) {
                    cursor.close();
                }
            }
        } else {
            addFiles(recordings, internalFolder(), INTERNAL);
            addFiles(recordings, sdFolder(context), SD_CARD);
        }
        UsbStorage.list(context, recordings);

        Collections.sort(recordings, new Comparator<Recording>() {
            @Override
            public int compare(Recording a, Recording b) {
                return a.modified == b.modified ? 0 : (a.modified < b.modified ? 1 : -1);
            }
        });
        return recordings;
    }

    static boolean isRecordingName(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.US);
        return lower.endsWith(".mp3") || lower.endsWith(".aac") || lower.endsWith(".ogg")
                || lower.endsWith(".flac") || lower.endsWith(".mp2") || lower.endsWith(".mka");
    }

    private static void addFiles(List<Recording> recordings, File folder, String storage) {
        File[] files = folder == null ? null : folder.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            String name = file.getName();
            if (!file.isFile() || !isRecordingName(name)) {
                continue;
            }
            Recording r = new Recording();
            r.name = name;
            r.path = file.getAbsolutePath();
            r.size = file.length();
            r.modified = file.lastModified();
            r.storage = storage;
            recordings.add(r);
        }
    }

    /** False when the file could not be removed (for example one saved by an earlier installation). */
    public static boolean delete(Context context, Recording recording) {
        try {
            if (recording.uri != null && USB.equals(recording.storage)) {
                return UsbStorage.delete(context, recording.uri);
            }
            if (recording.uri != null) {
                return context.getContentResolver().delete(recording.uri, null, null) > 0;
            }
            if (recording.path != null) {
                File file = new File(recording.path);
                boolean deleted = file.delete();
                if (deleted) {
                    MediaScannerConnection.scanFile(context.getApplicationContext(),
                            new String[] { recording.path }, null, null);
                }
                return deleted;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "could not delete " + recording.name, e);
        }
        return false;
    }
}
