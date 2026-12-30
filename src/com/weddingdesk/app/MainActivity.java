package com.weddingdesk.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_CAMERA = 1001;
    private static final int REQ_PICK_PHOTOS = 1002;
    private static final int REQ_PICK_FOLDER = 1003;

    private static final String STATE_PENDING_PHOTO = "pending_camera_photo";
    private static final String STATE_PENDING_TYPE = "pending_photo_type";
    private static final String STATE_PENDING_GROUP = "pending_photo_group";

    private WebView webView;
    private LedgerDbHelper db;
    private ExecutorService executor;

    private String pendingCameraFileName;
    private String pendingPhotoType = "ENVELOPE";
    private String pendingPhotoGroup = LedgerDbHelper.GROUP_UNASSIGNED;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            pendingCameraFileName = savedInstanceState.getString(STATE_PENDING_PHOTO, null);
            pendingPhotoType = savedInstanceState.getString(STATE_PENDING_TYPE, "ENVELOPE");
            pendingPhotoGroup = savedInstanceState.getString(STATE_PENDING_GROUP, LedgerDbHelper.GROUP_UNASSIGNED);
        }

        db = new LedgerDbHelper(this);
        executor = Executors.newSingleThreadExecutor();

        Window window = getWindow();
        window.setStatusBarColor(Color.parseColor("#1F4E78"));
        window.setNavigationBarColor(Color.WHITE);
        if (Build.VERSION.SDK_INT >= 27) {
            View decor = window.getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#1F4E78"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#F3F5F8"));
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setTextZoom(100);

        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient());
        webView.addJavascriptInterface(new AndroidBridge(), "AndroidApp");

        root.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top, bottom, left, right;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                    top = sys.top;
                    bottom = sys.bottom;
                    left = sys.left;
                    right = sys.right;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = insets.getSystemWindowInsetBottom();
                    left = insets.getSystemWindowInsetLeft();
                    right = insets.getSystemWindowInsetRight();
                }
                v.setPadding(left, top, right, bottom);
                return insets;
            }
        });

        setContentView(root);
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pendingCameraFileName != null) outState.putString(STATE_PENDING_PHOTO, pendingCameraFileName);
        outState.putString(STATE_PENDING_TYPE, pendingPhotoType);
        outState.putString(STATE_PENDING_GROUP, pendingPhotoGroup);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (executor != null) executor.shutdownNow();
        if (db != null) db.close();
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript("(window.handleAndroidBack && window.handleAndroidBack()) ? 'HANDLED' : 'EXIT'", value -> {
                if (!"\"HANDLED\"".equals(value)) {
                    super.onBackPressed();
                }
            });
        } else {
            super.onBackPressed();
        }
    }

    private File getPhotosDir() {
        File dir = new File(getFilesDir(), "photos");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private File getExportsDir() {
        File dir = new File(getFilesDir(), "exports");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private void notifyWeb(final String type, final String message) {
        runOnUiThread(() -> {
            if (webView == null) return;
            String safeMsg = JSONObject.quote(message == null ? "" : message);
            String safeType = JSONObject.quote(type == null ? "refresh" : type);
            webView.evaluateJavascript("window.onNativeEvent && window.onNativeEvent(" + safeType + ", " + safeMsg + ");", null);
        });
    }

    private void showToast(final String msg) {
        runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show());
    }

    private void launchCamera(String photoType, String defaultGroup) {
        try {
            pendingPhotoType = "GUESTBOOK".equals(photoType) ? "GUESTBOOK" : "ENVELOPE";
            pendingPhotoGroup = LedgerDbHelper.normalizeGroup(defaultGroup);

            String prefix = "GUESTBOOK".equals(pendingPhotoType) ? "GB_" : "WD_";
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date());
            String fileName = prefix + ts + ".jpg";
            File photoFile = new File(getPhotosDir(), fileName);
            if (!photoFile.exists()) photoFile.createNewFile();
            pendingCameraFileName = fileName;

            Uri photoUri = WeddingFileProvider.getUriForPhotoFile(this, fileName);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, photoUri);
            intent.setClipData(ClipData.newRawUri("photo", photoUri));
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQ_CAMERA);
        } catch (Exception e) {
            showToast("카메라를 열 수 없습니다: " + e.getMessage());
        }
    }

    private void launchGalleryPicker(String photoType, String defaultGroup) {
        try {
            pendingPhotoType = "GUESTBOOK".equals(photoType) ? "GUESTBOOK" : "ENVELOPE";
            pendingPhotoGroup = LedgerDbHelper.normalizeGroup(defaultGroup);

            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            // Try opening directly in Pictures/WeddingDesk so personal Camera roll isn't shown first
            if (Build.VERSION.SDK_INT >= 26) {
                Uri initial = Uri.parse("content://com.android.externalstorage.documents/document/primary%3APictures%2FWeddingDesk");
                intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial);
            }
            startActivityForResult(intent, REQ_PICK_PHOTOS);
        } catch (Exception e) {
            showToast("파일 선택 창을 열 수 없습니다: " + e.getMessage());
        }
    }

    private void launchDedicatedFolderPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_PICK_FOLDER);
        } catch (Exception e) {
            showToast("폴더 선택 창을 열 수 없습니다: " + e.getMessage());
        }
    }

    private void syncFromDedicatedFolder(final String photoType, final String defaultGroup) {
        final String treeUriStr = db.getSetting("dedicated_folder_uri", "").trim();
        if (treeUriStr.isEmpty()) {
            notifyWeb("toast", "먼저 설정(또는 전용 폴더 지정)에서 축의금 전용 폴더를 선택해 주세요.");
            return;
        }
        executor.execute(() -> {
            try {
                Uri treeUri = Uri.parse(treeUriStr);
                String docId = DocumentsContract.getTreeDocumentId(treeUri);
                Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
                Set<String> existing = db.getExistingPhotoDisplayNames();

                List<Long> addedIds = new ArrayList<>();
                String[] proj = new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                };
                Cursor c = getContentResolver().query(childrenUri, proj, null, null, null);
                if (c == null) {
                    notifyWeb("toast", "전용 폴더를 읽을 수 없습니다. 폴더를 다시 지정해 주세요.");
                    return;
                }
                try {
                    int idx = 0;
                    while (c.moveToNext()) {
                        String childId = c.getString(0);
                        String dispName = c.getString(1);
                        String mime = c.getString(2);
                        if (mime == null || !mime.startsWith("image/")) continue;
                        if (dispName == null || existing.contains(dispName)) continue;

                        Uri childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId);
                        String prefix = "GUESTBOOK".equals(photoType) ? "GB_" : "WD_";
                        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date());
                        String safeName = prefix + ts + "_f" + (++idx) + ".jpg";
                        File dest = new File(getPhotosDir(), safeName);
                        copyUriToFile(childUri, dest);
                        if (dest.length() > 100) {
                            long pid = db.addPhoto(dest.getAbsolutePath(), dispName, photoType, defaultGroup);
                            addedIds.add(pid);
                            existing.add(dispName);
                        } else {
                            dest.delete();
                        }
                    }
                } finally {
                    c.close();
                }

                if (addedIds.isEmpty()) {
                    notifyWeb("toast", "전용 폴더에 새로 추가된 사진이 없습니다.");
                } else {
                    notifyWeb("photoAdded", "전용 폴더에서 새 사진 " + addedIds.size() + "장 불러옴!");
                    boolean auto = "true".equals(db.getSetting("auto_analyze", "true"));
                    String key = db.getSetting("gemini_api_key", "").trim();
                    if (auto && !key.isEmpty()) {
                        for (Long pid : addedIds) {
                            processSinglePhoto(pid, false);
                        }
                    }
                }
            } catch (Exception e) {
                notifyWeb("toast", "전용 폴더 읽기 오류: 폴더를 다시 지정해 주세요.");
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_CAMERA) {
            if (pendingCameraFileName == null) return;
            final String fileName = pendingCameraFileName;
            final String pType = pendingPhotoType;
            final String pGroup = pendingPhotoGroup;
            pendingCameraFileName = null;
            final File photoFile = new File(getPhotosDir(), fileName);

            if (resultCode == RESULT_OK && photoFile.exists() && photoFile.length() > 100) {
                final boolean continuous = "true".equals(db.getSetting("continuous_camera", "false"));
                final boolean saveToGal = "true".equals(db.getSetting("save_to_gallery", "false"));

                executor.execute(() -> {
                    if (saveToGal) saveCopyToGallery(photoFile, fileName);
                    long photoId = db.addPhoto(photoFile.getAbsolutePath(), fileName, pType, pGroup);
                    notifyWeb("photoAdded", saveToGal ? "사진 저장됨 (갤러리 백업 완료)" : "사진 저장됨 (앱 전용 보관)");
                    boolean auto = "true".equals(db.getSetting("auto_analyze", "true"));
                    String key = db.getSetting("gemini_api_key", "").trim();
                    if (auto && !key.isEmpty()) {
                        processSinglePhoto(photoId, false);
                    }
                });

                if (continuous) {
                    // Immediately reopen camera for next envelope/page; pressing Back exits loop
                    launchCamera(pType, pGroup);
                }
            } else {
                if (photoFile.exists()) photoFile.delete();
            }
        } else if (requestCode == REQ_PICK_PHOTOS && resultCode == RESULT_OK && data != null) {
            final String pType = pendingPhotoType;
            final String pGroup = pendingPhotoGroup;
            final List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                ClipData cd = data.getClipData();
                for (int i = 0; i < cd.getItemCount(); i++) {
                    Uri u = cd.getItemAt(i).getUri();
                    if (u != null) uris.add(u);
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }

            if (uris.isEmpty()) return;
            executor.execute(() -> {
                List<Long> addedIds = new ArrayList<>();
                String prefix = "GUESTBOOK".equals(pType) ? "GB_" : "WD_";
                for (int i = 0; i < uris.size(); i++) {
                    Uri u = uris.get(i);
                    try {
                        String origName = queryFileName(u);
                        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date());
                        String safeName = prefix + ts + "_" + (i + 1) + ".jpg";
                        File dest = new File(getPhotosDir(), safeName);
                        copyUriToFile(u, dest);
                        if (dest.length() > 100) {
                            String display = (origName != null && !origName.trim().isEmpty()) ? origName : safeName;
                            long pid = db.addPhoto(dest.getAbsolutePath(), display, pType, pGroup);
                            addedIds.add(pid);
                        } else {
                            dest.delete();
                        }
                    } catch (Exception ignored) {}
                }
                if (!addedIds.isEmpty()) {
                    notifyWeb("photoAdded", addedIds.size() + "장 불러오기 완료");
                    boolean auto = "true".equals(db.getSetting("auto_analyze", "true"));
                    String key = db.getSetting("gemini_api_key", "").trim();
                    if (auto && !key.isEmpty()) {
                        for (Long pid : addedIds) {
                            processSinglePhoto(pid, false);
                        }
                    }
                }
            });
        } else if (requestCode == REQ_PICK_FOLDER && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri treeUri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            String niceName = docId;
            if (niceName != null && niceName.contains(":")) {
                niceName = niceName.substring(niceName.indexOf(':') + 1);
            }
            db.setSetting("dedicated_folder_uri", treeUri.toString());
            db.setSetting("dedicated_folder_name", niceName != null ? niceName : "지정 폴더");
            notifyWeb("toast", "전용 폴더 지정 완료: " + niceName);
        }
    }

    private String queryFileName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    private void copyUriToFile(Uri src, File dest) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(src);
             OutputStream out = new FileOutputStream(dest)) {
            if (in == null) throw new Exception("Cannot open input stream");
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private void saveCopyToGallery(File srcFile, String fileName) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/WeddingDesk");
                ContentResolver cr = getContentResolver();
                Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (InputStream in = new FileInputStream(srcFile);
                         OutputStream out = cr.openOutputStream(uri)) {
                        if (out != null) {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void processSinglePhoto(long photoId, boolean replaceExisting) {
        LedgerDbHelper.PhotoRecord p = db.getPhoto(photoId);
        if (p == null) return;

        String apiKey = db.getSetting("gemini_api_key", "").trim();
        String model = db.getSetting("gemini_model", GeminiClient.DEFAULT_MODEL).trim();
        String thinkingLevel = db.getSetting("thinking_level", "LOW").trim();
        boolean autoFallback = !"false".equals(db.getSetting("auto_fallback", "true"));
        String availCsv = db.getSetting("available_models", "").trim();

        if (apiKey.isEmpty()) {
            db.updatePhotoStatus(photoId, "ERROR", "설정에서 Gemini API 키를 입력해 주세요", 0);
            notifyWeb("toast", "설정 탭에서 Gemini API 키를 먼저 입력해 주세요.");
            return;
        }

        db.updatePhotoStatus(photoId, "PROCESSING", "AI가 빠르게 읽는 중...", -1);
        notifyWeb("refresh", "");

        try {
            if ("GUESTBOOK".equals(p.photoType)) {
                GeminiClient.AnalysisResult<GeminiClient.ParsedGuestbook> res =
                        GeminiClient.analyzeGuestbookPhoto(apiKey, model, thinkingLevel, autoFallback, availCsv, p.filePath);
                List<GeminiClient.ParsedGuestbook> parsed = res.items;
                String suffix = res.didFallback ? (" · " + res.usedModel + " 자동전환") : "";
                if (replaceExisting) db.deleteGuestbookByPhoto(photoId);
                if (parsed.isEmpty()) {
                    db.updatePhotoStatus(photoId, "DONE", "방명록 항목 없음" + suffix, 0);
                    notifyWeb("toast", p.displayName + ": 방명록에서 읽힌 이름이 없습니다.");
                } else {
                    for (GeminiClient.ParsedGuestbook item : parsed) {
                        db.addGuestbook(db.getNextGuestbookNo(), item.name, item.org, item.note, photoId);
                    }
                    db.updatePhotoStatus(photoId, "DONE", "방명록 " + parsed.size() + "명 완료" + suffix, parsed.size());
                    notifyWeb("toast", p.displayName + " → 방명록 " + parsed.size() + "명" + suffix);
                }
            } else {
                GeminiClient.AnalysisResult<GeminiClient.ParsedEnvelope> res =
                        GeminiClient.analyzeEnvelopePhoto(apiKey, model, thinkingLevel, autoFallback, availCsv, p.filePath);
                List<GeminiClient.ParsedEnvelope> parsed = res.items;
                String suffix = res.didFallback ? (" · " + res.usedModel + " 자동전환") : "";
                if (replaceExisting) db.deleteEntriesByPhoto(photoId);
                if (parsed.isEmpty()) {
                    db.updatePhotoStatus(photoId, "DONE", "인식된 봉투 없음" + suffix, 0);
                    notifyWeb("toast", p.displayName + ": 인식된 항목이 없습니다.");
                } else {
                    for (GeminiClient.ParsedEnvelope item : parsed) {
                        int assignedNo = db.getNextNo();
                        String resolvedGroup = (item.guestGroup != null && !item.guestGroup.isEmpty())
                                ? LedgerDbHelper.normalizeGroup(item.guestGroup)
                                : p.defaultGroup;
                        db.addEntry(assignedNo, resolvedGroup, item.name, item.org, item.amount, item.note, item.needsReview, photoId);
                    }
                    db.updatePhotoStatus(photoId, "DONE", parsed.size() + "건 완료" + suffix, parsed.size());
                    notifyWeb("toast", p.displayName + " → " + parsed.size() + "건 완료" + suffix);
                }
            }
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : "분석 오류";
            db.updatePhotoStatus(photoId, "ERROR", msg, -1);
            notifyWeb("toast", msg);
        }
    }

    private String saveBytesToDownloadsAndShare(byte[] data, String fileName, String mimeType, boolean shareAfter) throws Exception {
        File internalFile = new File(getExportsDir(), fileName);
        try (FileOutputStream fos = new FileOutputStream(internalFile)) {
            fos.write(data);
        }

        String savedLocation = "내 파일 > 다운로드/" + fileName;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                ContentResolver cr = getContentResolver();
                Uri dlUri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (dlUri != null) {
                    try (OutputStream out = cr.openOutputStream(dlUri)) {
                        if (out != null) out.write(data);
                    }
                }
            } else {
                File pubDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!pubDir.exists()) pubDir.mkdirs();
                File pubFile = new File(pubDir, fileName);
                try (FileOutputStream fos = new FileOutputStream(pubFile)) {
                    fos.write(data);
                }
            }
        } catch (Exception e) {
            savedLocation = "앱 내부 저장소/" + fileName;
        }

        if (shareAfter) {
            final Uri shareUri = WeddingFileProvider.getUriForExportFile(this, fileName);
            runOnUiThread(() -> {
                try {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType(mimeType);
                    send.putExtra(Intent.EXTRA_STREAM, shareUri);
                    send.putExtra(Intent.EXTRA_SUBJECT, fileName);
                    send.setClipData(ClipData.newRawUri(fileName, shareUri));
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(send, "엑셀 파일 공유 (카톡·이메일 등)"));
                } catch (Exception ex) {
                    showToast("공유 창을 열 수 없습니다: " + ex.getMessage());
                }
            });
        }
        return savedLocation;
    }

    public class AndroidBridge {

        @JavascriptInterface
        public String getStateJson() {
            return db.toStateJson();
        }

        @JavascriptInterface
        public void saveSetting(String key, String value) {
            db.setSetting(key, value);
        }

        @JavascriptInterface
        public long addEntry(int no, String guestGroup, String name, String org, long amount, String note, boolean needsReview, long photoId) {
            long id = db.addEntry(no, guestGroup, name, org, amount, note, needsReview, photoId);
            notifyWeb("refresh", "");
            return id;
        }

        @JavascriptInterface
        public void updateEntry(long id, int no, String guestGroup, String name, String org, long amount, String note, boolean needsReview) {
            db.updateEntry(id, no, guestGroup, name, org, amount, note, needsReview);
            notifyWeb("refresh", "");
        }

        @JavascriptInterface
        public void updateEntryGroup(long id, String guestGroup) {
            db.updateEntryGroup(id, guestGroup);
            notifyWeb("refresh", "");
        }

        @JavascriptInterface
        public void applyGuestbookMatch(long entryId, String correctedName, String gbOrg) {
            db.applyGuestbookMatchToEntry(entryId, correctedName, gbOrg);
            notifyWeb("toast", "방명록 이름('" + correctedName + "')으로 교정 완료!");
        }

        @JavascriptInterface
        public void deleteEntry(long id) {
            db.deleteEntry(id);
            notifyWeb("refresh", "");
        }

        @JavascriptInterface
        public void toggleReview(long id) {
            db.toggleReview(id);
            notifyWeb("refresh", "");
        }

        @JavascriptInterface
        public void clearAllEntries() {
            db.clearAllEntries();
            notifyWeb("toast", "축의금 명단이 초기화되었습니다.");
        }

        // Guestbook bridge
        @JavascriptInterface
        public long addGuestbook(String name, String org, String note) {
            long id = db.addGuestbook(0, name, org, note, 0);
            notifyWeb("refresh", "");
            return id;
        }

        @JavascriptInterface
        public void updateGuestbook(long id, String name, String org, String note) {
            db.updateGuestbook(id, name, org, note);
            notifyWeb("refresh", "");
        }

        @JavascriptInterface
        public void deleteGuestbook(long id) {
            db.deleteGuestbook(id);
            notifyWeb("refresh", "");
        }

        @JavascriptInterface
        public void clearAllGuestbook() {
            db.clearAllGuestbook();
            notifyWeb("toast", "방명록 명단이 초기화되었습니다.");
        }

        @JavascriptInterface
        public void loadSampleData() {
            int start = db.getNextNo();
            db.addEntry(start, "신부 본인", "이영희", "대학 동기", 100000, "", false, 0);
            db.addEntry(start + 1, "신부 본인", "정수진", "직장 동료", 100000, "", false, 0);
            db.addEntry(start + 2, "신부 본인", "김민지", "", 50000, "대리 전달", false, 0);
            db.addEntry(start + 3, "신부 부친", "박성우", "OO건설", 200000, "이름 끝자 확인", true, 0);
            db.addEntry(start + 4, "신부 모친", "강미숙", "성당 모임", 100000, "", false, 0);
            db.addEntry(start + 5, "형제·친척", "한도윤", "외삼촌", 500000, "", false, 0);

            db.addGuestbook(0, "이영희", "대학 동기", "", 0);
            db.addGuestbook(0, "정수진", "직장 동료", "", 0);
            db.addGuestbook(0, "박성호", "OO건설", "", 0); // 1-char fuzzy match demo!
            db.addGuestbook(0, "강미숙", "성당 모임", "", 0);
            db.addGuestbook(0, "한도윤", "외삼촌", "", 0);
            db.addGuestbook(0, "오태양", "신부 동창", "계좌이체", 0);

            notifyWeb("toast", "신부측 봉투 6건 + 방명록 6건 예시가 추가되었습니다.");
        }

        @JavascriptInterface
        public void takePhoto(final String photoType, final String defaultGroup) {
            runOnUiThread(() -> launchCamera(photoType, defaultGroup));
        }

        @JavascriptInterface
        public void pickPhotos(final String photoType, final String defaultGroup) {
            runOnUiThread(() -> launchGalleryPicker(photoType, defaultGroup));
        }

        @JavascriptInterface
        public void pickDedicatedFolder() {
            runOnUiThread(() -> launchDedicatedFolderPicker());
        }

        @JavascriptInterface
        public void syncDedicatedFolder(final String photoType, final String defaultGroup) {
            syncFromDedicatedFolder(photoType, defaultGroup);
        }

        @JavascriptInterface
        public void analyzePhoto(final long photoId, final boolean replaceExisting) {
            executor.execute(() -> processSinglePhoto(photoId, replaceExisting));
        }

        @JavascriptInterface
        public void analyzePendingPhotos() {
            executor.execute(() -> {
                List<LedgerDbHelper.PhotoRecord> pending = db.getPendingPhotos();
                if (pending.isEmpty()) {
                    notifyWeb("toast", "분석 대기 중인 사진이 없습니다.");
                    return;
                }
                String key = db.getSetting("gemini_api_key", "").trim();
                if (key.isEmpty()) {
                    notifyWeb("toast", "설정 탭에서 Gemini API 키를 먼저 입력해 주세요.");
                    return;
                }
                notifyWeb("toast", pending.size() + "장 순차 분석 시작...");
                for (LedgerDbHelper.PhotoRecord p : pending) {
                    processSinglePhoto(p.id, false);
                }
                notifyWeb("toast", "대기 사진 분석이 완료되었습니다.");
            });
        }

        @JavascriptInterface
        public void deletePhoto(final long photoId) {
            executor.execute(() -> {
                LedgerDbHelper.PhotoRecord p = db.getPhoto(photoId);
                if (p != null) {
                    File f = new File(p.filePath);
                    if (f.exists()) f.delete();
                }
                db.deletePhoto(photoId);
                notifyWeb("toast", "사진이 목록에서 삭제되었습니다.");
            });
        }

        @JavascriptInterface
        public String getPhotoDataUrl(long photoId, int maxDim) {
            try {
                LedgerDbHelper.PhotoRecord p = db.getPhoto(photoId);
                if (p == null) return "";
                int dim = maxDim > 0 ? maxDim : 1200;
                return GeminiClient.encodeBitmapToDataUrl(p.filePath, dim, dim <= 300 ? 70 : 82);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void testApiKey(final String apiKey, final String model) {
            executor.execute(() -> {
                try {
                    String msg = GeminiClient.testConnection(apiKey, model);
                    notifyWeb("apiTestOk", msg);
                } catch (Exception e) {
                    notifyWeb("apiTestFail", e.getMessage() != null ? e.getMessage() : "연결 실패");
                }
            });
        }

        @JavascriptInterface
        public void fetchAvailableModels(final String apiKey) {
            executor.execute(() -> {
                try {
                    String modelsJson = GeminiClient.listAvailableModelsJson(apiKey);
                    try {
                        org.json.JSONArray arr = new org.json.JSONArray(modelsJson);
                        StringBuilder csv = new StringBuilder();
                        for (int i = 0; i < arr.length(); i++) {
                            String id = arr.getJSONObject(i).optString("id", "").trim();
                            if (!id.isEmpty()) {
                                if (csv.length() > 0) csv.append(',');
                                csv.append(id);
                            }
                        }
                        db.setSetting("available_models", csv.toString());
                    } catch (Exception ignored) {}
                    notifyWeb("modelsLoaded", modelsJson);
                } catch (Exception e) {
                    notifyWeb("apiTestFail", e.getMessage() != null ? e.getMessage() : "모델 목록 조회 실패");
                }
            });
        }

        @JavascriptInterface
        public void exportXlsx(final boolean shareAfter) {
            executor.execute(() -> {
                try {
                    String title = db.getSetting("event_title", "신부측 결혼식 축의금 명단");
                    List<LedgerDbHelper.Entry> entries = db.getAllEntries();
                    List<XlsxExporter.RowItem> rows = new ArrayList<>();
                    for (LedgerDbHelper.Entry e : entries) {
                        rows.add(new XlsxExporter.RowItem(e.no, e.guestGroup, e.name, e.org, e.amount, e.note, e.needsReview, e.photoName));
                    }

                    List<LedgerDbHelper.GuestbookEntry> gbEntries = db.getAllGuestbook();
                    List<XlsxExporter.GuestbookItem> gbRows = new ArrayList<>();
                    for (LedgerDbHelper.GuestbookEntry g : gbEntries) {
                        gbRows.add(new XlsxExporter.GuestbookItem(g.no, g.name, g.org, g.note, g.photoName));
                    }

                    XlsxExporter.CashCheck cc = new XlsxExporter.CashCheck();
                    cc.c50000 = db.getLongSetting("cash_50000");
                    cc.c10000 = db.getLongSetting("cash_10000");
                    cc.c5000 = db.getLongSetting("cash_5000");
                    cc.c1000 = db.getLongSetting("cash_1000");
                    cc.checkAmt = db.getLongSetting("cash_check");
                    cc.transferAmt = db.getLongSetting("cash_transfer");

                    byte[] bytes = XlsxExporter.buildXlsxBytes(title, rows, gbRows, cc);
                    String safeBase = title.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
                    if (safeBase.isEmpty()) safeBase = "결혼식_축의금";
                    String ts = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.KOREA).format(new Date());
                    String fileName = safeBase + "_" + ts + ".xlsx";

                    String loc = saveBytesToDownloadsAndShare(
                            bytes,
                            fileName,
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            shareAfter);
                    notifyWeb("toast", shareAfter ? "엑셀 생성 완료! 공유 대상을 선택하세요." : ("저장 완료: " + loc));
                } catch (Exception e) {
                    notifyWeb("toast", "엑셀 저장 실패: " + e.getMessage());
                }
            });
        }

        @JavascriptInterface
        public void exportCsv(final boolean shareAfter) {
            executor.execute(() -> {
                try {
                    String title = db.getSetting("event_title", "신부측 결혼식 축의금 명단");
                    List<LedgerDbHelper.Entry> entries = db.getAllEntries();
                    StringBuilder sb = new StringBuilder();
                    sb.append('\uFEFF');
                    sb.append("봉투번호,구분(누구손님),성함,소속/관계,금액(원),비고,확인상태,원본사진\r\n");
                    for (LedgerDbHelper.Entry e : entries) {
                        sb.append(e.no).append(',')
                                .append(csvEsc(e.guestGroup)).append(',')
                                .append(csvEsc(e.name)).append(',')
                                .append(csvEsc(e.org)).append(',')
                                .append(e.amount).append(',')
                                .append(csvEsc(e.note)).append(',')
                                .append(e.needsReview ? "확인 필요" : "완료").append(',')
                                .append(csvEsc(e.photoName)).append("\r\n");
                    }
                    String safeBase = title.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
                    if (safeBase.isEmpty()) safeBase = "결혼식_축의금";
                    String ts = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.KOREA).format(new Date());
                    String fileName = safeBase + "_" + ts + ".csv";

                    String loc = saveBytesToDownloadsAndShare(
                            sb.toString().getBytes(StandardCharsets.UTF_8),
                            fileName,
                            "text/csv",
                            shareAfter);
                    notifyWeb("toast", shareAfter ? "CSV 생성 완료!" : ("저장 완료: " + loc));
                } catch (Exception e) {
                    notifyWeb("toast", "CSV 저장 실패: " + e.getMessage());
                }
            });
        }

        @JavascriptInterface
        public String getAppVersion() {
            return "1.3.0";
        }

        @JavascriptInterface
        public void checkAppUpdate(final boolean silent) {
            new Thread(() -> {
                java.net.HttpURLConnection conn = null;
                try {
                    java.net.URL url = new java.net.URL("https://api.github.com/repos/Ghee99/wedding-desk-app/releases/latest");
                    conn = (java.net.HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(12000);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "WeddingDesk-Android/1.3.0");
                    conn.setRequestProperty("Connection", "close");

                    int code = conn.getResponseCode();
                    if (code != 200) {
                        if (!silent) notifyWeb("updateError", "업데이트 확인 실패 (HTTP " + code + ")");
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    try (java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                    }
                    JSONObject rel = new JSONObject(sb.toString());
                    String tag = rel.optString("tag_name", "").trim();
                    String htmlUrl = rel.optString("html_url", "https://github.com/Ghee99/wedding-desk-app/releases/latest");
                    String apkUrl = "https://github.com/Ghee99/wedding-desk-app/raw/main/releases/WeddingDesk_latest.apk";
                    org.json.JSONArray assets = rel.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.optJSONObject(i);
                            if (a == null) continue;
                            String name = a.optString("name", "").toLowerCase();
                            if (name.endsWith(".apk")) {
                                String dl = a.optString("browser_download_url", "");
                                if (!dl.isEmpty()) {
                                    apkUrl = dl;
                                    break;
                                }
                            }
                        }
                    }

                    if (isNewerVersion(tag, "1.3.0")) {
                        JSONObject payload = new JSONObject();
                        payload.put("tag", tag);
                        payload.put("apkUrl", apkUrl);
                        payload.put("pageUrl", htmlUrl);
                        notifyWeb("updateAvailable", payload.toString());
                    } else if (!silent) {
                        notifyWeb("updateUpToDate", "현재 최신 버전(v1.3.0)을 사용 중입니다.");
                    }
                } catch (Exception e) {
                    if (!silent) {
                        notifyWeb("updateError", "업데이트 서버에 연결할 수 없습니다. 인터넷 연결을 확인해 주세요.");
                    }
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }).start();
        }

        private boolean isNewerVersion(String latestTag, String currentVer) {
            if (latestTag == null || latestTag.trim().isEmpty()) return false;
            String a = latestTag.trim().replaceFirst("^[vV]", "");
            String b = currentVer.trim().replaceFirst("^[vV]", "");
            String[] pa = a.split("[^0-9]+");
            String[] pb = b.split("[^0-9]+");
            int len = Math.max(pa.length, pb.length);
            for (int i = 0; i < len; i++) {
                int va = (i < pa.length && !pa[i].isEmpty()) ? Integer.parseInt(pa[i]) : 0;
                int vb = (i < pb.length && !pb[i].isEmpty()) ? Integer.parseInt(pb[i]) : 0;
                if (va != vb) return va > vb;
            }
            return false;
        }

        @JavascriptInterface
        public void openExternalUrl(final String url) {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    showToast("브라우저를 열 수 없습니다.");
                }
            });
        }

        private String csvEsc(String s) {
            if (s == null) return "";
            if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
                return "\"" + s.replace("\"", "\"\"") + "\"";
            }
            return s;
        }
    }
}
