package com.weddingdesk.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

public class WeddingFileProvider extends ContentProvider {
    public static final String AUTHORITY = "com.weddingdesk.app.fileprovider";

    public static Uri getUriForExportFile(Context context, String fileName) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("exports")
                .appendPath(fileName)
                .build();
    }

    public static Uri getUriForPhotoFile(Context context, String fileName) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("photos")
                .appendPath(fileName)
                .build();
    }

    private File resolveFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null) throw new FileNotFoundException("No context");
        java.util.List<String> segs = uri.getPathSegments();
        if (segs == null || segs.size() != 2) {
            throw new FileNotFoundException("Invalid URI: " + uri);
        }
        String folder = segs.get(0);
        String name = segs.get(1);
        if (name.contains("..") || name.contains("/") || name.contains("\\")) {
            throw new FileNotFoundException("Invalid filename");
        }
        File baseDir;
        if ("exports".equals(folder)) {
            baseDir = new File(ctx.getFilesDir(), "exports");
        } else if ("photos".equals(folder)) {
            baseDir = new File(ctx.getFilesDir(), "photos");
        } else {
            throw new FileNotFoundException("Unknown folder: " + folder);
        }
        return new File(baseDir, name);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File file = resolveFile(uri);
            String[] cols = (projection != null && projection.length > 0)
                    ? projection
                    : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor cursor = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                    row[i] = file.getName();
                } else if (OpenableColumns.SIZE.equals(cols[i])) {
                    row[i] = file.exists() ? file.length() : 0L;
                } else {
                    row[i] = null;
                }
            }
            cursor.addRow(row);
            return cursor;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        String last = uri.getLastPathSegment();
        if (last == null) return "application/octet-stream";
        String lower = last.toLowerCase();
        if (lower.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (lower.endsWith(".csv")) return "text/csv";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".png")) return "image/png";
        return "application/octet-stream";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolveFile(uri);
        int pfdMode = "w".equals(mode) || "rw".equals(mode) || "rwt".equals(mode)
                ? (ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE)
                : ParcelFileDescriptor.MODE_READ_ONLY;
        if ((pfdMode & ParcelFileDescriptor.MODE_CREATE) != 0) {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
        }
        return ParcelFileDescriptor.open(file, pfdMode);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
