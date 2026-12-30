package com.weddingdesk.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class LedgerDbHelper extends SQLiteOpenHelper {
    private static final String DB_NAME = "wedding_desk.db";
    private static final int DB_VERSION = 4;

    public static final String GROUP_UNASSIGNED = "미분류";
    public static final String GROUP_BRIDE = "신부 본인";
    public static final String GROUP_FATHER = "신부 부친";
    public static final String GROUP_MOTHER = "신부 모친";
    public static final String GROUP_FAMILY = "형제·친척";

    public static class Entry {
        public long id;
        public int no;
        public String guestGroup;
        public String name;
        public String org;
        public long amount;
        public String note;
        public boolean needsReview;
        public long photoId;
        public String photoName;
        public String createdAt;
    }

    public static class GuestbookEntry {
        public long id;
        public int no;
        public String name;
        public String org;
        public String note;
        public long photoId;
        public String photoName;
        public String createdAt;
    }

    public static class PhotoRecord {
        public long id;
        public String filePath;
        public String displayName;
        public String photoType; // ENVELOPE, GUESTBOOK
        public String defaultGroup;
        public String status; // PENDING, PROCESSING, DONE, ERROR
        public String statusMsg;
        public int itemCount;
        public String createdAt;
    }

    public LedgerDbHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE photos ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "file_path TEXT NOT NULL,"
                + "display_name TEXT NOT NULL,"
                + "photo_type TEXT NOT NULL DEFAULT 'ENVELOPE',"
                + "default_group TEXT NOT NULL DEFAULT '미분류',"
                + "status TEXT NOT NULL DEFAULT 'PENDING',"
                + "status_msg TEXT DEFAULT '',"
                + "item_count INTEGER NOT NULL DEFAULT 0,"
                + "created_at TEXT NOT NULL"
                + ")");

        db.execSQL("CREATE TABLE entries ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "no INTEGER NOT NULL,"
                + "guest_group TEXT NOT NULL DEFAULT '미분류',"
                + "name TEXT NOT NULL,"
                + "org TEXT DEFAULT '',"
                + "amount INTEGER NOT NULL DEFAULT 0,"
                + "note TEXT DEFAULT '',"
                + "needs_review INTEGER NOT NULL DEFAULT 0,"
                + "photo_id INTEGER NOT NULL DEFAULT 0,"
                + "created_at TEXT NOT NULL"
                + ")");

        db.execSQL("CREATE TABLE guestbook ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "no INTEGER NOT NULL,"
                + "name TEXT NOT NULL,"
                + "org TEXT DEFAULT '',"
                + "note TEXT DEFAULT '',"
                + "photo_id INTEGER NOT NULL DEFAULT 0,"
                + "created_at TEXT NOT NULL"
                + ")");

        db.execSQL("CREATE TABLE settings ("
                + "key TEXT PRIMARY KEY,"
                + "value TEXT"
                + ")");

        setSettingInternal(db, "event_title", "신부측 결혼식 축의금 명단");
        setSettingInternal(db, "gemini_api_key", "");
        setSettingInternal(db, "gemini_model", "gemini-helium");
        setSettingInternal(db, "thinking_level", "LOW");
        setSettingInternal(db, "auto_fallback", "true");
        setSettingInternal(db, "available_models", "");
        setSettingInternal(db, "auto_analyze", "true");
        setSettingInternal(db, "continuous_camera", "false");
        setSettingInternal(db, "save_to_gallery", "false");
        setSettingInternal(db, "dedicated_folder_uri", "");
        setSettingInternal(db, "dedicated_folder_name", "");
        setSettingInternal(db, "cash_50000", "0");
        setSettingInternal(db, "cash_10000", "0");
        setSettingInternal(db, "cash_5000", "0");
        setSettingInternal(db, "cash_1000", "0");
        setSettingInternal(db, "cash_check", "0");
        setSettingInternal(db, "cash_transfer", "0");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("UPDATE settings SET value = 'gemini-helium' WHERE key = 'gemini_model' AND (value LIKE 'gemini-2.%' OR value = '')");
        }
        if (oldVersion < 3) {
            safeAddColumn(db, "entries", "guest_group", "TEXT NOT NULL DEFAULT '미분류'");
            safeAddColumn(db, "photos", "photo_type", "TEXT NOT NULL DEFAULT 'ENVELOPE'");
            safeAddColumn(db, "photos", "default_group", "TEXT NOT NULL DEFAULT '미분류'");
            db.execSQL("CREATE TABLE IF NOT EXISTS guestbook ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "no INTEGER NOT NULL,"
                    + "name TEXT NOT NULL,"
                    + "org TEXT DEFAULT '',"
                    + "note TEXT DEFAULT '',"
                    + "photo_id INTEGER NOT NULL DEFAULT 0,"
                    + "created_at TEXT NOT NULL"
                    + ")");
            setSettingIfMissing(db, "thinking_level", "LOW");
            setSettingIfMissing(db, "continuous_camera", "false");
            setSettingIfMissing(db, "save_to_gallery", "false");
            setSettingIfMissing(db, "dedicated_folder_uri", "");
            setSettingIfMissing(db, "dedicated_folder_name", "");
            setSettingIfMissing(db, "cash_50000", "0");
            setSettingIfMissing(db, "cash_10000", "0");
            setSettingIfMissing(db, "cash_5000", "0");
            setSettingIfMissing(db, "cash_1000", "0");
            setSettingIfMissing(db, "cash_check", "0");
            setSettingIfMissing(db, "cash_transfer", "0");
        }
        if (oldVersion < 4) {
            setSettingIfMissing(db, "auto_fallback", "true");
            setSettingIfMissing(db, "available_models", "");
        }
    }

    private static void safeAddColumn(SQLiteDatabase db, String table, String col, String defSql) {
        try {
            db.execSQL("ALTER TABLE " + table + " ADD COLUMN " + col + " " + defSql);
        } catch (Exception ignored) {
            // Column already exists
        }
    }

    private static void setSettingIfMissing(SQLiteDatabase db, String key, String value) {
        ContentValues cv = new ContentValues();
        cv.put("key", key);
        cv.put("value", value == null ? "" : value);
        db.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private static void setSettingInternal(SQLiteDatabase db, String key, String value) {
        ContentValues cv = new ContentValues();
        cv.put("key", key);
        cv.put("value", value == null ? "" : value);
        db.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public static String normalizeGroup(String raw) {
        if (raw == null || raw.trim().isEmpty()) return GROUP_UNASSIGNED;
        String s = raw.trim();
        if (s.equals(GROUP_BRIDE) || s.equals("신부") || s.equals("본인") || s.equals("신")) return GROUP_BRIDE;
        if (s.equals(GROUP_FATHER) || s.equals("부친") || s.equals("아버지") || s.equals("아빠") || s.equals("부") || s.equals("아")) return GROUP_FATHER;
        if (s.equals(GROUP_MOTHER) || s.equals("모친") || s.equals("어머니") || s.equals("엄마") || s.equals("모") || s.equals("어")) return GROUP_MOTHER;
        if (s.equals(GROUP_FAMILY) || s.equals("친척") || s.equals("형제") || s.equals("자매") || s.equals("가족") || s.equals("친")) return GROUP_FAMILY;
        return GROUP_UNASSIGNED;
    }

    public void setSetting(String key, String value) {
        setSettingInternal(getWritableDatabase(), key, value);
    }

    public String getSetting(String key, String defaultValue) {
        Cursor c = getReadableDatabase().rawQuery("SELECT value FROM settings WHERE key = ?", new String[]{key});
        try {
            if (c.moveToFirst()) {
                String v = c.getString(0);
                return v != null ? v : defaultValue;
            }
            return defaultValue;
        } finally {
            c.close();
        }
    }

    public long getLongSetting(String key) {
        try {
            String v = getSetting(key, "0").replaceAll("[^0-9]", "");
            return v.isEmpty() ? 0L : Long.parseLong(v);
        } catch (Exception e) {
            return 0L;
        }
    }

    public Map<String, String> getAllSettings() {
        Map<String, String> map = new HashMap<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT key, value FROM settings", null);
        try {
            while (c.moveToNext()) {
                map.put(c.getString(0), c.getString(1) == null ? "" : c.getString(1));
            }
        } finally {
            c.close();
        }
        return map;
    }

    private static String nowIso() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA).format(new Date());
    }

    public synchronized int getNextNo() {
        Cursor c = getReadableDatabase().rawQuery("SELECT COALESCE(MAX(no), 0) + 1 FROM entries", null);
        try {
            return c.moveToFirst() ? Math.max(1, c.getInt(0)) : 1;
        } finally {
            c.close();
        }
    }

    public synchronized int getNextGuestbookNo() {
        Cursor c = getReadableDatabase().rawQuery("SELECT COALESCE(MAX(no), 0) + 1 FROM guestbook", null);
        try {
            return c.moveToFirst() ? Math.max(1, c.getInt(0)) : 1;
        } finally {
            c.close();
        }
    }

    public synchronized long addEntry(int no, String guestGroup, String name, String org, long amount, String note, boolean needsReview, long photoId) {
        if (no <= 0) no = getNextNo();
        ContentValues cv = new ContentValues();
        cv.put("no", no);
        cv.put("guest_group", normalizeGroup(guestGroup));
        cv.put("name", name == null ? "" : name.trim());
        cv.put("org", org == null ? "" : org.trim());
        cv.put("amount", Math.max(0, amount));
        cv.put("note", note == null ? "" : note.trim());
        cv.put("needs_review", needsReview ? 1 : 0);
        cv.put("photo_id", photoId);
        cv.put("created_at", nowIso());
        return getWritableDatabase().insert("entries", null, cv);
    }

    public synchronized void updateEntry(long id, int no, String guestGroup, String name, String org, long amount, String note, boolean needsReview) {
        ContentValues cv = new ContentValues();
        cv.put("no", Math.max(1, no));
        cv.put("guest_group", normalizeGroup(guestGroup));
        cv.put("name", name == null ? "" : name.trim());
        cv.put("org", org == null ? "" : org.trim());
        cv.put("amount", Math.max(0, amount));
        cv.put("note", note == null ? "" : note.trim());
        cv.put("needs_review", needsReview ? 1 : 0);
        getWritableDatabase().update("entries", cv, "id = ?", new String[]{String.valueOf(id)});
    }

    public synchronized void updateEntryGroup(long id, String guestGroup) {
        ContentValues cv = new ContentValues();
        cv.put("guest_group", normalizeGroup(guestGroup));
        getWritableDatabase().update("entries", cv, "id = ?", new String[]{String.valueOf(id)});
    }

    public synchronized void applyGuestbookMatchToEntry(long entryId, String correctedName, String gbOrg) {
        Cursor c = getReadableDatabase().rawQuery("SELECT org FROM entries WHERE id = ?", new String[]{String.valueOf(entryId)});
        String curOrg = "";
        try {
            if (c.moveToFirst()) curOrg = c.getString(0) == null ? "" : c.getString(0).trim();
        } finally {
            c.close();
        }
        ContentValues cv = new ContentValues();
        cv.put("name", correctedName == null ? "" : correctedName.trim());
        if (curOrg.isEmpty() && gbOrg != null && !gbOrg.trim().isEmpty()) {
            cv.put("org", gbOrg.trim());
        }
        cv.put("needs_review", 0);
        getWritableDatabase().update("entries", cv, "id = ?", new String[]{String.valueOf(entryId)});
    }

    public synchronized void toggleReview(long id) {
        getWritableDatabase().execSQL("UPDATE entries SET needs_review = CASE WHEN needs_review = 1 THEN 0 ELSE 1 END WHERE id = ?", new Object[]{id});
    }

    public synchronized void deleteEntry(long id) {
        getWritableDatabase().delete("entries", "id = ?", new String[]{String.valueOf(id)});
    }

    public synchronized void deleteEntriesByPhoto(long photoId) {
        getWritableDatabase().delete("entries", "photo_id = ?", new String[]{String.valueOf(photoId)});
    }

    public synchronized void clearAllEntries() {
        getWritableDatabase().delete("entries", null, null);
    }

    public synchronized List<Entry> getAllEntries() {
        List<Entry> list = new ArrayList<>();
        String sql = "SELECT e.id, e.no, e.guest_group, e.name, e.org, e.amount, e.note, e.needs_review, e.photo_id, COALESCE(p.display_name, ''), e.created_at "
                + "FROM entries e LEFT JOIN photos p ON e.photo_id = p.id ORDER BY e.no ASC, e.id ASC";
        Cursor c = getReadableDatabase().rawQuery(sql, null);
        try {
            while (c.moveToNext()) {
                Entry e = new Entry();
                e.id = c.getLong(0);
                e.no = c.getInt(1);
                e.guestGroup = normalizeGroup(c.getString(2));
                e.name = c.getString(3);
                e.org = c.getString(4);
                e.amount = c.getLong(5);
                e.note = c.getString(6);
                e.needsReview = c.getInt(7) == 1;
                e.photoId = c.getLong(8);
                e.photoName = c.getString(9);
                e.createdAt = c.getString(10);
                list.add(e);
            }
        } finally {
            c.close();
        }
        return list;
    }

    // Guestbook CRUD
    public synchronized long addGuestbook(int no, String name, String org, String note, long photoId) {
        if (no <= 0) no = getNextGuestbookNo();
        ContentValues cv = new ContentValues();
        cv.put("no", no);
        cv.put("name", name == null ? "" : name.trim());
        cv.put("org", org == null ? "" : org.trim());
        cv.put("note", note == null ? "" : note.trim());
        cv.put("photo_id", photoId);
        cv.put("created_at", nowIso());
        return getWritableDatabase().insert("guestbook", null, cv);
    }

    public synchronized void updateGuestbook(long id, String name, String org, String note) {
        ContentValues cv = new ContentValues();
        cv.put("name", name == null ? "" : name.trim());
        cv.put("org", org == null ? "" : org.trim());
        cv.put("note", note == null ? "" : note.trim());
        getWritableDatabase().update("guestbook", cv, "id = ?", new String[]{String.valueOf(id)});
    }

    public synchronized void deleteGuestbook(long id) {
        getWritableDatabase().delete("guestbook", "id = ?", new String[]{String.valueOf(id)});
    }

    public synchronized void deleteGuestbookByPhoto(long photoId) {
        getWritableDatabase().delete("guestbook", "photo_id = ?", new String[]{String.valueOf(photoId)});
    }

    public synchronized void clearAllGuestbook() {
        getWritableDatabase().delete("guestbook", null, null);
    }

    public synchronized List<GuestbookEntry> getAllGuestbook() {
        List<GuestbookEntry> list = new ArrayList<>();
        String sql = "SELECT g.id, g.no, g.name, g.org, g.note, g.photo_id, COALESCE(p.display_name, ''), g.created_at "
                + "FROM guestbook g LEFT JOIN photos p ON g.photo_id = p.id ORDER BY g.no ASC, g.id ASC";
        Cursor c = getReadableDatabase().rawQuery(sql, null);
        try {
            while (c.moveToNext()) {
                GuestbookEntry g = new GuestbookEntry();
                g.id = c.getLong(0);
                g.no = c.getInt(1);
                g.name = c.getString(2);
                g.org = c.getString(3);
                g.note = c.getString(4);
                g.photoId = c.getLong(5);
                g.photoName = c.getString(6);
                g.createdAt = c.getString(7);
                list.add(g);
            }
        } finally {
            c.close();
        }
        return list;
    }

    // Photos CRUD
    public synchronized long addPhoto(String filePath, String displayName, String photoType, String defaultGroup) {
        ContentValues cv = new ContentValues();
        cv.put("file_path", filePath);
        cv.put("display_name", displayName);
        cv.put("photo_type", "GUESTBOOK".equals(photoType) ? "GUESTBOOK" : "ENVELOPE");
        cv.put("default_group", normalizeGroup(defaultGroup));
        cv.put("status", "PENDING");
        cv.put("status_msg", "분석 대기중");
        cv.put("item_count", 0);
        cv.put("created_at", nowIso());
        return getWritableDatabase().insert("photos", null, cv);
    }

    public synchronized Set<String> getExistingPhotoDisplayNames() {
        Set<String> set = new HashSet<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT display_name FROM photos", null);
        try {
            while (c.moveToNext()) {
                if (c.getString(0) != null) set.add(c.getString(0));
            }
        } finally {
            c.close();
        }
        return set;
    }

    public synchronized void updatePhotoStatus(long photoId, String status, String msg, int itemCount) {
        ContentValues cv = new ContentValues();
        cv.put("status", status);
        cv.put("status_msg", msg == null ? "" : msg);
        if (itemCount >= 0) cv.put("item_count", itemCount);
        getWritableDatabase().update("photos", cv, "id = ?", new String[]{String.valueOf(photoId)});
    }

    public synchronized PhotoRecord getPhoto(long photoId) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, file_path, display_name, photo_type, default_group, status, status_msg, item_count, created_at FROM photos WHERE id = ?",
                new String[]{String.valueOf(photoId)});
        try {
            if (c.moveToFirst()) return cursorToPhoto(c);
            return null;
        } finally {
            c.close();
        }
    }

    public synchronized List<PhotoRecord> getAllPhotos() {
        List<PhotoRecord> list = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, file_path, display_name, photo_type, default_group, status, status_msg, item_count, created_at FROM photos ORDER BY id DESC", null);
        try {
            while (c.moveToNext()) list.add(cursorToPhoto(c));
        } finally {
            c.close();
        }
        return list;
    }

    public synchronized List<PhotoRecord> getPendingPhotos() {
        List<PhotoRecord> list = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, file_path, display_name, photo_type, default_group, status, status_msg, item_count, created_at FROM photos WHERE status IN ('PENDING', 'ERROR') ORDER BY id ASC", null);
        try {
            while (c.moveToNext()) list.add(cursorToPhoto(c));
        } finally {
            c.close();
        }
        return list;
    }

    public synchronized void deletePhoto(long photoId) {
        getWritableDatabase().delete("photos", "id = ?", new String[]{String.valueOf(photoId)});
    }

    private static PhotoRecord cursorToPhoto(Cursor c) {
        PhotoRecord p = new PhotoRecord();
        p.id = c.getLong(0);
        p.filePath = c.getString(1);
        p.displayName = c.getString(2);
        p.photoType = c.getString(3) != null ? c.getString(3) : "ENVELOPE";
        p.defaultGroup = normalizeGroup(c.getString(4));
        p.status = c.getString(5);
        p.statusMsg = c.getString(6);
        p.itemCount = c.getInt(7);
        p.createdAt = c.getString(8);
        return p;
    }

    public synchronized String toStateJson() {
        try {
            JSONObject root = new JSONObject();

            JSONObject settingsObj = new JSONObject();
            for (Map.Entry<String, String> kv : getAllSettings().entrySet()) {
                settingsObj.put(kv.getKey(), kv.getValue());
            }
            root.put("settings", settingsObj);
            root.put("nextNo", getNextNo());

            JSONArray entriesArr = new JSONArray();
            for (Entry e : getAllEntries()) {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("no", e.no);
                o.put("guestGroup", e.guestGroup);
                o.put("name", e.name);
                o.put("org", e.org);
                o.put("amount", e.amount);
                o.put("note", e.note);
                o.put("needsReview", e.needsReview);
                o.put("photoId", e.photoId);
                o.put("photoName", e.photoName);
                o.put("createdAt", e.createdAt);
                entriesArr.put(o);
            }
            root.put("entries", entriesArr);

            JSONArray gbArr = new JSONArray();
            for (GuestbookEntry g : getAllGuestbook()) {
                JSONObject o = new JSONObject();
                o.put("id", g.id);
                o.put("no", g.no);
                o.put("name", g.name);
                o.put("org", g.org);
                o.put("note", g.note);
                o.put("photoId", g.photoId);
                o.put("photoName", g.photoName);
                o.put("createdAt", g.createdAt);
                gbArr.put(o);
            }
            root.put("guestbook", gbArr);

            JSONArray photosArr = new JSONArray();
            for (PhotoRecord p : getAllPhotos()) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("displayName", p.displayName);
                o.put("photoType", p.photoType);
                o.put("defaultGroup", p.defaultGroup);
                o.put("status", p.status);
                o.put("statusMsg", p.statusMsg);
                o.put("itemCount", p.itemCount);
                o.put("createdAt", p.createdAt);
                photosArr.put(o);
            }
            root.put("photos", photosArr);

            return root.toString();
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }
}
