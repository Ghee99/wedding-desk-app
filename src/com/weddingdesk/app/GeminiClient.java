package com.weddingdesk.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class GeminiClient {

    public static final String DEFAULT_MODEL = "gemini-helium";

    // Ordered from highest intelligence to highest free-tier quota
    private static final List<String> QUALITY_LADDER = Arrays.asList(
            "gemini-helium",
            "gemini-4-helium",
            "gemini-4-hydrogen",
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-3.5-flash-lite"
    );

    public static class ApiHttpException extends Exception {
        public final int httpCode;

        public ApiHttpException(int httpCode, String message) {
            super(message);
            this.httpCode = httpCode;
        }
    }

    public static class AnalysisResult<T> {
        public final List<T> items;
        public final String usedModel;
        public final boolean didFallback;

        public AnalysisResult(List<T> items, String usedModel, boolean didFallback) {
            this.items = items;
            this.usedModel = usedModel;
            this.didFallback = didFallback;
        }
    }

    public static class ParsedEnvelope {
        public String guestGroup;
        public String name;
        public String org;
        public long amount;
        public String note;
        public boolean needsReview;
    }

    public static class ParsedGuestbook {
        public String name;
        public String org;
        public String note;
    }

    public static Bitmap loadOrientedBitmap(String filePath, int maxDim) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(filePath, bounds);

        int sampleSize = 1;
        int longest = Math.max(bounds.outWidth, bounds.outHeight);
        while (longest / sampleSize > maxDim * 2) {
            sampleSize *= 2;
        }

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize;
        Bitmap bmp = BitmapFactory.decodeFile(filePath, opts);
        if (bmp == null) {
            throw new Exception("이미지 파일을 읽을 수 없습니다.");
        }

        int rotation = 0;
        try {
            ExifInterface exif = new ExifInterface(filePath);
            int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90) rotation = 90;
            else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) rotation = 180;
            else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) rotation = 270;
        } catch (Exception ignored) {}

        float scale = 1.0f;
        int curMax = Math.max(bmp.getWidth(), bmp.getHeight());
        if (curMax > maxDim) {
            scale = (float) maxDim / curMax;
        }

        if (rotation != 0 || scale < 0.99f) {
            Matrix m = new Matrix();
            if (scale < 0.99f) m.postScale(scale, scale);
            if (rotation != 0) m.postRotate(rotation);
            Bitmap transformed = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (transformed != bmp) bmp.recycle();
            bmp = transformed;
        }
        return bmp;
    }

    public static String encodeBitmapToDataUrl(String filePath, int maxDim, int quality) throws Exception {
        Bitmap bmp = loadOrientedBitmap(filePath, maxDim);
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, baos);
            String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
            return "data:image/jpeg;base64," + b64;
        } finally {
            bmp.recycle();
        }
    }

    private static String normalizeModel(String model) {
        if (model == null || model.trim().isEmpty()) return DEFAULT_MODEL;
        String m = model.trim();
        if (m.startsWith("models/")) m = m.substring("models/".length());
        return m;
    }

    private static void applyThinkingConfig(JSONObject genConfig, String model, String requestedLevel) {
        try {
            String lvl = (requestedLevel == null || requestedLevel.trim().isEmpty()) ? "LOW" : requestedLevel.trim().toUpperCase();
            if (!lvl.equals("MINIMAL") && !lvl.equals("LOW") && !lvl.equals("MEDIUM") && !lvl.equals("HIGH")) {
                lvl = "LOW";
            }
            if (model.contains("helium") || model.equals("gemini-3.5-flash-lite")) {
                genConfig.put("thinkingConfig", new JSONObject().put("thinkingLevel", lvl));
            } else if (model.startsWith("gemini-4-")) {
                if (lvl.equals("MINIMAL")) lvl = "LOW";
                genConfig.put("thinkingConfig", new JSONObject().put("thinkingLevel", lvl));
            }
        } catch (Exception ignored) {}
    }

    public static List<String> buildFallbackChain(String primaryModel, boolean autoFallback, String availableModelsCsv) {
        String primary = normalizeModel(primaryModel);
        LinkedHashSet<String> chain = new LinkedHashSet<>();
        chain.add(primary);
        if (!autoFallback) {
            return new ArrayList<>(chain);
        }

        Set<String> knownAvailable = new HashSet<>();
        if (availableModelsCsv != null && !availableModelsCsv.trim().isEmpty()) {
            for (String part : availableModelsCsv.split(",")) {
                String p = normalizeModel(part);
                if (!p.isEmpty()) knownAvailable.add(p);
            }
        }

        // Add models from QUALITY_LADDER in descending intelligence order
        for (String candidate : QUALITY_LADDER) {
            // Avoid trying both gemini-helium and gemini-4-helium if they are aliases of the same quota
            if ((primary.equals("gemini-helium") && candidate.equals("gemini-4-helium"))
                    || (primary.equals("gemini-4-helium") && candidate.equals("gemini-helium"))) {
                continue;
            }
            if (!knownAvailable.isEmpty() && !knownAvailable.contains(candidate)) {
                continue;
            }
            chain.add(candidate);
        }

        // If user fetched available models and none of the ladder matched, fall back to any remaining flash/hydrogen models
        if (!knownAvailable.isEmpty()) {
            for (String m : knownAvailable) {
                if (m.contains("carbon") || m.contains("neon") || m.contains("pro")) continue;
                chain.add(m);
            }
        }

        return new ArrayList<>(chain);
    }

    public static String listAvailableModelsJson(String apiKey) throws Exception {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new Exception("API 키를 먼저 입력해 주세요.");
        }
        String resp = sendRequest("GET", "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100", apiKey.trim(), null, 20000);
        JSONObject json = new JSONObject(resp);
        JSONArray models = json.optJSONArray("models");
        JSONArray out = new JSONArray();
        if (models != null) {
            for (int i = 0; i < models.length(); i++) {
                JSONObject m = models.optJSONObject(i);
                if (m == null) continue;
                String name = m.optString("name", "");
                if (name.startsWith("models/")) name = name.substring("models/".length());
                if (!name.startsWith("gemini-")) continue;
                if (name.contains("tts") || name.contains("embedding") || name.contains("live")
                        || name.contains("transcribe") || name.contains("image") || name.contains("omni")
                        || name.contains("robotics") || name.contains("decision")) {
                    continue;
                }
                JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                boolean supportsGen = false;
                if (methods != null) {
                    for (int j = 0; j < methods.length(); j++) {
                        if ("generateContent".equals(methods.optString(j))) {
                            supportsGen = true;
                            break;
                        }
                    }
                }
                if (supportsGen) {
                    JSONObject item = new JSONObject();
                    item.put("id", name);
                    item.put("label", m.optString("displayName", name));
                    out.put(item);
                }
            }
        }
        return out.toString();
    }

    public static String testConnection(String apiKey, String model) throws Exception {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new Exception("API 키를 먼저 입력해 주세요.");
        }
        String useModel = normalizeModel(model);
        String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/" + useModel + ":generateContent";

        JSONObject body = new JSONObject();
        JSONArray contents = new JSONArray();
        JSONObject content = new JSONObject();
        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", "OK"));
        content.put("parts", parts);
        contents.put(content);
        body.put("contents", contents);

        JSONObject genConfig = new JSONObject();
        applyThinkingConfig(genConfig, useModel, "MINIMAL");
        if (genConfig.length() > 0) body.put("generationConfig", genConfig);

        String resp = sendRequest("POST", endpoint, apiKey.trim(), body.toString(), 25000);
        JSONObject json = new JSONObject(resp);
        if (json.has("candidates")) {
            return "연결 성공 (" + useModel + ")";
        }
        throw new Exception("응답 형식이 올바르지 않습니다.");
    }

    private static class RawVisionOutput {
        String rawText;
        String usedModel;
        boolean didFallback;
    }

    private static RawVisionOutput callVisionJsonWithFallback(
            String apiKey,
            String primaryModel,
            String thinkingLevel,
            boolean autoFallback,
            String availableModelsCsv,
            String filePath,
            String prompt) throws Exception {

        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new Exception("설정 탭에서 Gemini API 키를 먼저 입력해 주세요.");
        }
        File f = new File(filePath);
        if (!f.exists()) {
            throw new Exception("사진 파일을 찾을 수 없습니다.");
        }

        // Encode image once and reuse across fallback models
        Bitmap bmp = loadOrientedBitmap(filePath, 1280);
        String base64Img;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, baos);
            base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
        } finally {
            bmp.recycle();
        }

        List<String> candidates = buildFallbackChain(primaryModel, autoFallback, availableModelsCsv);
        Exception lastErr = null;

        for (int i = 0; i < candidates.size(); i++) {
            String useModel = candidates.get(i);
            try {
                String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/" + useModel + ":generateContent";
                JSONObject textPart = new JSONObject().put("text", prompt);
                JSONObject inlineData = new JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", base64Img);
                JSONObject imgPart = new JSONObject().put("inlineData", inlineData);

                JSONArray parts = new JSONArray().put(textPart).put(imgPart);
                JSONArray contents = new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts));
                JSONObject genConfig = new JSONObject().put("responseMimeType", "application/json");
                applyThinkingConfig(genConfig, useModel, thinkingLevel);

                JSONObject body = new JSONObject()
                        .put("contents", contents)
                        .put("generationConfig", genConfig);

                String respStr = sendRequest("POST", endpoint, apiKey.trim(), body.toString(), 90000);
                JSONObject resp = new JSONObject(respStr);
                JSONArray respCands = resp.optJSONArray("candidates");
                if (respCands == null || respCands.length() == 0) {
                    throw new Exception("AI 응답이 비어 있습니다.");
                }
                JSONObject contentObj = respCands.getJSONObject(0).optJSONObject("content");
                JSONArray respParts = contentObj != null ? contentObj.optJSONArray("parts") : null;
                String rawText = extractAnswerText(respParts);
                if (rawText == null || rawText.trim().isEmpty()) {
                    throw new Exception("AI 응답 텍스트를 찾을 수 없습니다.");
                }

                RawVisionOutput out = new RawVisionOutput();
                out.rawText = rawText;
                out.usedModel = useModel;
                out.didFallback = (i > 0);
                return out;
            } catch (ApiHttpException ex) {
                lastErr = ex;
                // Fallback to next best model on 429 (quota/RPM), 404 (not found), 503/500 (overload), or 403 (tier restriction)
                boolean fallbackable = (ex.httpCode == 429 || ex.httpCode == 404 || ex.httpCode == 503 || ex.httpCode == 500 || ex.httpCode == 403);
                if (fallbackable && i < candidates.size() - 1) {
                    try { Thread.sleep(600); } catch (InterruptedException ignored) {}
                    continue;
                }
                throw ex;
            }
        }

        if (lastErr != null) throw lastErr;
        throw new Exception("사용 가능한 모델로 분석에 실패했습니다.");
    }

    public static AnalysisResult<ParsedEnvelope> analyzeEnvelopePhoto(
            String apiKey, String model, String thinkingLevel, boolean autoFallback, String availableModelsCsv, String filePath) throws Exception {

        String prompt = "한국 결혼식 신부측 축의금 봉투 사진이야(1장 또는 여러 장). 모든 봉투를 읽어 JSON 배열만 출력해.\n"
                + "규칙:\n"
                + "1. 순서: 사진에 봉투가 여러 장 있으면 반드시 윗줄 왼쪽→오른쪽, 다음 아랫줄 왼쪽→오른쪽(Z자 순서)으로 배열에 담아.\n"
                + "2. name: 하객 성함(한글/한자). 여러 명이면 그대로 표기.\n"
                + "3. org: 회사/학교/모임/관계. 적혀있지 않으면 반드시 빈 문자열(\"\")로 둬. '축 결혼', '祝 結婚', '축 화혼', '근하', '축 성혼' 같은 인사말은 절대 org에 넣지 마.\n"
                + "4. amount: 원 단위 정수. 봉투 구석에 '5', '10', '10만', '십만', '50,000' 등 적혀있으면 원 단위 환산(5->50000, 10->100000). 금액이 전혀 없으면 0, needs_review=true, note='금액 미기재'.\n"
                + "5. guest_group: 봉투 구석 메모에 '신'/'본'(신부 본인), '부'/'아'(신부 부친), '모'/'어'(신부 모친), '친'/'형'/'자'(형제·친척) 표기가 있을 때만 해당 값으로 넣고, 없으면 빈 문자열(\"\").\n"
                + "6. note: '대리', '계좌이체', 애매한 글자 설명 등 참고 메모만.\n"
                + "7. needs_review: 글씨가 흐리거나 불확실하거나 금액이 0이면 true, 아니면 false.\n"
                + "스키마: [{\"name\":\"홍길동\",\"org\":\"\",\"amount\":100000,\"guest_group\":\"\",\"note\":\"\",\"needs_review\":false}]";

        RawVisionOutput raw = callVisionJsonWithFallback(apiKey, model, thinkingLevel, autoFallback, availableModelsCsv, filePath, prompt);
        JSONArray arr = parseToJsonArray(raw.rawText);

        List<ParsedEnvelope> result = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            ParsedEnvelope item = new ParsedEnvelope();
            item.name = o.optString("name", "").trim();
            item.org = cleanGreetingFromOrg(o.optString("org", "").trim());
            item.guestGroup = o.optString("guest_group", "").trim();
            long amt = o.optLong("amount", 0);
            if (amt > 0 && amt < 1000) amt *= 10000L;
            item.amount = Math.max(0, amt);
            item.note = o.optString("note", "").trim();
            item.needsReview = o.optBoolean("needs_review", false);
            if (item.amount == 0) {
                item.needsReview = true;
                if (item.note.isEmpty()) item.note = "금액 확인 필요";
            }
            if (!item.name.isEmpty() || item.amount > 0) {
                if (item.name.isEmpty()) {
                    item.name = "(성함 미확인)";
                    item.needsReview = true;
                }
                result.add(item);
            }
        }
        return new AnalysisResult<>(result, raw.usedModel, raw.didFallback);
    }

    public static AnalysisResult<ParsedGuestbook> analyzeGuestbookPhoto(
            String apiKey, String model, String thinkingLevel, boolean autoFallback, String availableModelsCsv, String filePath) throws Exception {

        String prompt = "한국 결혼식 방명록(축의록) 사진이야. 적혀 있는 하객 줄을 위에서 아래 순서대로 모두 읽어 JSON 배열만 출력해.\n"
                + "규칙:\n"
                + "1. name: 하객 성함 (공백 없이 깔끔하게).\n"
                + "2. org: 소속/관계/회사/모임명. 안 적혀 있으면 빈 문자열(\"\").\n"
                + "3. note: 축하 문구가 아닌 실무 메모(예: 대리, 동반 2인 등)가 있으면 적고, 없으면 빈 문자열(\"\").\n"
                + "스키마: [{\"name\":\"홍길동\",\"org\":\"OO회사\",\"note\":\"\"}]";

        RawVisionOutput raw = callVisionJsonWithFallback(apiKey, model, thinkingLevel, autoFallback, availableModelsCsv, filePath, prompt);
        JSONArray arr = parseToJsonArray(raw.rawText);

        List<ParsedGuestbook> result = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            ParsedGuestbook item = new ParsedGuestbook();
            item.name = o.optString("name", "").trim();
            item.org = cleanGreetingFromOrg(o.optString("org", "").trim());
            item.note = o.optString("note", "").trim();
            if (!item.name.isEmpty()) {
                result.add(item);
            }
        }
        return new AnalysisResult<>(result, raw.usedModel, raw.didFallback);
    }

    private static String cleanGreetingFromOrg(String org) {
        if (org == null) return "";
        String s = org.trim();
        String compact = s.replaceAll("\\s+", "");
        if (compact.equals("축결혼") || compact.equals("祝結婚") || compact.equals("축화혼")
                || compact.equals("祝華婚") || compact.equals("축성혼") || compact.equals("근하")
                || compact.equals("결혼축하") || compact.equals("축하합니다")) {
            return "";
        }
        return s;
    }

    private static String extractAnswerText(JSONArray parts) {
        if (parts == null) return null;
        String fallback = null;
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p == null || !p.has("text")) continue;
            String t = p.optString("text", "").trim();
            if (t.isEmpty()) continue;
            if (!p.optBoolean("thought", false)) {
                return t;
            }
            fallback = t;
        }
        return fallback;
    }

    private static JSONArray parseToJsonArray(String rawText) throws Exception {
        String cleaned = rawText.trim();
        if (cleaned.startsWith("```")) {
            int firstNl = cleaned.indexOf('\n');
            int lastFence = cleaned.lastIndexOf("```");
            if (firstNl > 0 && lastFence > firstNl) {
                cleaned = cleaned.substring(firstNl + 1, lastFence).trim();
            }
        }
        if (cleaned.startsWith("[")) {
            return new JSONArray(cleaned);
        } else if (cleaned.startsWith("{")) {
            JSONObject obj = new JSONObject(cleaned);
            if (obj.has("items") && obj.get("items") instanceof JSONArray) {
                return obj.getJSONArray("items");
            }
            return new JSONArray().put(obj);
        } else {
            int s = cleaned.indexOf('[');
            int e = cleaned.lastIndexOf(']');
            if (s >= 0 && e > s) {
                return new JSONArray(cleaned.substring(s, e + 1));
            }
            throw new Exception("인식 결과를 해석할 수 없습니다.");
        }
    }

    private static String extractApiErrorMessage(String body) {
        if (body == null || body.trim().isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(body);
            JSONObject err = obj.optJSONObject("error");
            if (err != null) {
                String msg = err.optString("message", "").trim();
                if (!msg.isEmpty()) return msg;
            }
        } catch (Exception ignored) {}
        String s = body.replaceAll("\\s+", " ").trim();
        return s.length() > 140 ? s.substring(0, 140) + "..." : s;
    }

    private static String sendRequest(String method, String urlStr, String apiKey, String jsonBody, int readTimeoutMs) throws Exception {
        int maxAttempts = 2;
        Exception lastEx = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod(method);
                conn.setConnectTimeout(25000);
                conn.setReadTimeout(Math.max(readTimeoutMs, 60000));
                conn.setUseCaches(false);
                conn.setRequestProperty("Connection", "close");
                conn.setRequestProperty("x-goog-api-key", apiKey);
                conn.setRequestProperty("Accept", "application/json");

                if (jsonBody != null) {
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    byte[] outBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                    conn.setFixedLengthStreamingMode(outBytes.length);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(outBytes);
                    }
                }

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder sb = new StringBuilder();
                if (is != null) {
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                    }
                }

                if (code >= 200 && code < 300) {
                    return sb.toString();
                }

                if ((code == 502 || code == 503 || code == 504) && attempt < maxAttempts) {
                    try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
                    continue;
                }

                String detail = extractApiErrorMessage(sb.toString());
                if (code == 401 || code == 403) {
                    throw new ApiHttpException(code, "API 키/권한 오류 (HTTP " + code + "): " + detail);
                }
                if (code == 404) {
                    throw new ApiHttpException(code, "모델 없음 (HTTP 404): " + detail);
                }
                if (code == 429) {
                    throw new ApiHttpException(code, "요청 한도 초과 (HTTP 429): 잠시 후 다시 시도하세요.");
                }
                if (code == 400) {
                    throw new ApiHttpException(code, "요청 오류 (HTTP 400): " + detail);
                }
                throw new ApiHttpException(code, "AI 서버 오류 (HTTP " + code + "): " + detail);
            } catch (ApiHttpException e) {
                throw e;
            } catch (java.net.SocketTimeoutException e) {
                lastEx = new Exception("AI 응답 시간 초과: 설정에서 속도를 '빠름(LOW)' 또는 '초고속(MINIMAL)'으로 낮춰보세요.");
                if (attempt < maxAttempts) {
                    try { Thread.sleep(1200); } catch (InterruptedException ignored) {}
                    continue;
                }
                throw lastEx;
            } catch (java.io.EOFException | java.net.ConnectException | javax.net.ssl.SSLException e) {
                lastEx = new Exception("모바일 네트워크 연결이 잠깐 끊겼습니다. 다시 눌러주세요.");
                if (attempt < maxAttempts) {
                    try { Thread.sleep(1200); } catch (InterruptedException ignored) {}
                    continue;
                }
                throw lastEx;
            } catch (java.net.UnknownHostException e) {
                throw new Exception("오프라인 상태입니다. 사진은 안전하게 저장되었으니 인터넷 연결 후 분석해 주세요.");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw lastEx != null ? lastEx : new Exception("네트워크 요청에 실패했습니다.");
    }
}
