package com.weddingdesk.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class XlsxExporter {

    public static class RowItem {
        public int no;
        public String guestGroup;
        public String name;
        public String org;
        public long amount;
        public String note;
        public boolean needsReview;
        public String photoName;

        public RowItem(int no, String guestGroup, String name, String org, long amount, String note, boolean needsReview, String photoName) {
            this.no = no;
            this.guestGroup = (guestGroup == null || guestGroup.trim().isEmpty()) ? "미분류" : guestGroup.trim();
            this.name = name == null ? "" : name.trim();
            this.org = org == null ? "" : org.trim();
            this.amount = Math.max(0, amount);
            this.note = note == null ? "" : note.trim();
            this.needsReview = needsReview;
            this.photoName = photoName == null ? "" : photoName.trim();
        }
    }

    public static class GuestbookItem {
        public int no;
        public String name;
        public String org;
        public String note;
        public String photoName;

        public GuestbookItem(int no, String name, String org, String note, String photoName) {
            this.no = no;
            this.name = name == null ? "" : name.trim();
            this.org = org == null ? "" : org.trim();
            this.note = note == null ? "" : note.trim();
            this.photoName = photoName == null ? "" : photoName.trim();
        }
    }

    public static class CashCheck {
        public long c50000;
        public long c10000;
        public long c5000;
        public long c1000;
        public long checkAmt;
        public long transferAmt;
    }

    private static String xmlEsc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&apos;"); break;
                default:
                    if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') sb.append(c);
                    break;
            }
        }
        return sb.toString();
    }

    private static String strCell(String ref, String val, int style) {
        return "<c r=\"" + ref + "\" t=\"inlineStr\" s=\"" + style + "\"><is><t>" + xmlEsc(val) + "</t></is></c>";
    }

    private static String numCell(String ref, long val, int style) {
        return "<c r=\"" + ref + "\" s=\"" + style + "\"><v>" + val + "</v></c>";
    }

    private static String formulaCell(String ref, String formula, long cachedVal, int style) {
        return "<c r=\"" + ref + "\" s=\"" + style + "\"><f>" + xmlEsc(formula) + "</f><v>" + cachedVal + "</v></c>";
    }

    private static String formulaStrCell(String ref, String formula, String cachedStr, int style) {
        return "<c r=\"" + ref + "\" t=\"str\" s=\"" + style + "\"><f>" + xmlEsc(formula) + "</f><v>" + xmlEsc(cachedStr) + "</v></c>";
    }

    private static String normName(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "");
    }

    public static byte[] buildXlsxBytes(String eventTitle, List<RowItem> rawItems, List<GuestbookItem> rawGuestbook, CashCheck cash) throws IOException {
        List<RowItem> items = new ArrayList<>(rawItems != null ? rawItems : Collections.<RowItem>emptyList());
        Collections.sort(items, new Comparator<RowItem>() {
            @Override
            public int compare(RowItem a, RowItem b) {
                return Integer.compare(a.no, b.no);
            }
        });

        List<GuestbookItem> guestbook = new ArrayList<>(rawGuestbook != null ? rawGuestbook : Collections.<GuestbookItem>emptyList());
        Collections.sort(guestbook, new Comparator<GuestbookItem>() {
            @Override
            public int compare(GuestbookItem a, GuestbookItem b) {
                return Integer.compare(a.no, b.no);
            }
        });

        CashCheck cc = cash != null ? cash : new CashCheck();

        Set<String> gbNames = new HashSet<>();
        for (GuestbookItem g : guestbook) {
            String n = normName(g.name);
            if (!n.isEmpty()) gbNames.add(n);
        }

        Set<String> envNames = new HashSet<>();
        for (RowItem it : items) {
            String n = normName(it.name);
            if (!n.isEmpty()) envNames.add(n);
        }

        String title = (eventTitle == null || eventTitle.trim().isEmpty()) ? "신부측 결혼식 축의금 명단" : eventTitle.trim();
        int count = items.size();
        int gbCount = guestbook.size();
        long totalAmt = 0;
        long reviewCount = 0;
        long gbMatchedCount = 0;
        long gbUnmatchedCount = 0;

        for (RowItem it : items) {
            totalAmt += it.amount;
            if (it.needsReview) reviewCount++;
            if (gbCount > 0) {
                if (gbNames.contains(normName(it.name))) gbMatchedCount++;
                else gbUnmatchedCount++;
            }
        }

        int lastDataRow = Math.max(2, count + 1);
        int totalRow = lastDataRow + 1;
        int lastGbRow = Math.max(2, gbCount + 1);

        // ============================================================
        // Sheet 1: 축의금 명단
        // ============================================================
        StringBuilder s1 = new StringBuilder();
        s1.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
        s1.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">\n");
        s1.append("  <sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>\n");
        s1.append("  <cols>\n");
        s1.append("    <col min=\"1\" max=\"1\" width=\"10\" customWidth=\"1\"/>\n");
        s1.append("    <col min=\"2\" max=\"2\" width=\"13\" customWidth=\"1\"/>\n");
        s1.append("    <col min=\"3\" max=\"3\" width=\"13\" customWidth=\"1\"/>\n");
        s1.append("    <col min=\"4\" max=\"4\" width=\"20\" customWidth=\"1\"/>\n");
        s1.append("    <col min=\"5\" max=\"5\" width=\"15\" customWidth=\"1\"/>\n");
        s1.append("    <col min=\"6\" max=\"6\" width=\"18\" customWidth=\"1\"/>\n");
        s1.append("    <col min=\"7\" max=\"7\" width=\"26\" customWidth=\"1\"/>\n");
        s1.append("    <col min=\"8\" max=\"8\" width=\"12\" customWidth=\"1\"/>\n");
        s1.append("    <col min=\"9\" max=\"9\" width=\"20\" customWidth=\"1\"/>\n");
        s1.append("  </cols>\n");
        s1.append("  <sheetData>\n");

        s1.append("    <row r=\"1\" ht=\"26\" customHeight=\"1\">");
        s1.append(strCell("A1", "봉투번호", 1));
        s1.append(strCell("B1", "구분(누구손님)", 1));
        s1.append(strCell("C1", "성함", 1));
        s1.append(strCell("D1", "소속 / 관계", 1));
        s1.append(strCell("E1", "금액(원)", 1));
        s1.append(strCell("F1", "방명록 대조", 1));
        s1.append(strCell("G1", "비고", 1));
        s1.append(strCell("H1", "확인상태", 1));
        s1.append(strCell("I1", "원본사진", 1));
        s1.append("</row>\n");

        for (int i = 0; i < count; i++) {
            RowItem it = items.get(i);
            int r = i + 2;
            int cStyle = it.needsReview ? 7 : 2;
            int lStyle = it.needsReview ? 8 : 3;
            int aStyle = it.needsReview ? 9 : 4;

            s1.append("    <row r=\"").append(r).append("\" ht=\"21\" customHeight=\"1\">");
            s1.append(numCell("A" + r, it.no, cStyle));
            s1.append(strCell("B" + r, it.guestGroup, cStyle));
            s1.append(strCell("C" + r, it.name, lStyle));
            s1.append(strCell("D" + r, it.org, lStyle));
            s1.append(numCell("E" + r, it.amount, aStyle));

            if (gbCount > 0) {
                boolean matched = gbNames.contains(normName(it.name));
                String cached = matched ? "참석(일치)" : "방명록 없음(대리추정)";
                String f = "IF(COUNTIF('방명록 대조'!$B$2:$B$" + lastGbRow + ",C" + r + ")>0,\"참석(일치)\",\"방명록 없음(대리추정)\")";
                s1.append(formulaStrCell("F" + r, f, cached, matched ? (it.needsReview ? 7 : 10) : cStyle));
            } else {
                s1.append(strCell("F" + r, "방명록 미등록", cStyle));
            }

            s1.append(strCell("G" + r, it.note, lStyle));
            s1.append(strCell("H" + r, it.needsReview ? "확인 필요" : "완료", cStyle));
            s1.append(strCell("I" + r, it.photoName, lStyle));
            s1.append("</row>\n");
        }

        String countFormula = count > 0 ? "COUNTA(C2:C" + lastDataRow + ")" : "0";
        String sumFormula = count > 0 ? "SUM(E2:E" + lastDataRow + ")" : "0";
        s1.append("    <row r=\"").append(totalRow).append("\" ht=\"25\" customHeight=\"1\">");
        s1.append(strCell("A" + totalRow, "합계", 5));
        s1.append(strCell("B" + totalRow, "", 5));
        s1.append(formulaCell("C" + totalRow, countFormula, count, 5));
        s1.append(strCell("D" + totalRow, "명", 5));
        s1.append(formulaCell("E" + totalRow, sumFormula, totalAmt, 6));
        s1.append(strCell("F" + totalRow, "", 5));
        s1.append(strCell("G" + totalRow, "", 5));
        s1.append(strCell("H" + totalRow, "", 5));
        s1.append(strCell("I" + totalRow, "", 5));
        s1.append("</row>\n");
        s1.append("  </sheetData>\n");
        s1.append("</worksheet>");

        // ============================================================
        // Sheet 2: 요약 정산 (전체요약 + 누구손님별 정산 + 금액대별 + 현금시재검산)
        // ============================================================
        String[] groups = new String[]{"신부 본인", "신부 부친", "신부 모친", "형제·친척", "미분류"};
        long[] denoms = new long[]{30000, 50000, 100000, 150000, 200000, 300000, 500000, 1000000};
        long avgAmt = count > 0 ? Math.round((double) totalAmt / count) : 0;

        StringBuilder s2 = new StringBuilder();
        s2.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
        s2.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">\n");
        s2.append("  <cols>\n");
        s2.append("    <col min=\"1\" max=\"1\" width=\"24\" customWidth=\"1\"/>\n");
        s2.append("    <col min=\"2\" max=\"2\" width=\"18\" customWidth=\"1\"/>\n");
        s2.append("    <col min=\"3\" max=\"3\" width=\"18\" customWidth=\"1\"/>\n");
        s2.append("    <col min=\"4\" max=\"4\" width=\"4\" customWidth=\"1\"/>\n");
        s2.append("    <col min=\"5\" max=\"5\" width=\"20\" customWidth=\"1\"/>\n");
        s2.append("    <col min=\"6\" max=\"6\" width=\"14\" customWidth=\"1\"/>\n");
        s2.append("    <col min=\"7\" max=\"7\" width=\"18\" customWidth=\"1\"/>\n");
        s2.append("  </cols>\n");
        s2.append("  <sheetData>\n");

        // Row 1: Title
        s2.append("    <row r=\"1\" ht=\"28\" customHeight=\"1\">")
                .append(strCell("A1", title + " - 요약 정산", 1))
                .append(strCell("B1", "", 1))
                .append(strCell("C1", "", 1))
                .append(strCell("E1", "현금 시재 검산 (실제 vs 장부)", 1))
                .append(strCell("F1", "", 1))
                .append(strCell("G1", "", 1))
                .append("</row>\n");

        // Row 3: Section Headers (Left: 요약, Right: 시재)
        s2.append("    <row r=\"3\" ht=\"24\" customHeight=\"1\">")
                .append(strCell("A3", "전체 요약", 1))
                .append(strCell("B3", "집계 값", 1))
                .append(strCell("C3", "단위", 1))
                .append(strCell("E3", "권종 / 항목", 1))
                .append(strCell("F3", "매수 / 입력", 1))
                .append(strCell("G3", "금액 (원)", 1))
                .append("</row>\n");

        long v50k = cc.c50000 * 50000L;
        long v10k = cc.c10000 * 10000L;
        long v5k = cc.c5000 * 5000L;
        long v1k = cc.c1000 * 1000L;
        long cashSubtotal = v50k + v10k + v5k + v1k;
        long actualTotal = cashSubtotal + cc.checkAmt + cc.transferAmt;
        long diffAmt = actualTotal - totalAmt;

        // Row 4
        s2.append("    <row r=\"4\" ht=\"22\" customHeight=\"1\">")
                .append(strCell("A4", "총 하객 수", 3))
                .append(formulaCell("B4", count > 0 ? "COUNTA('축의금 명단'!C2:C" + lastDataRow + ")" : "0", count, 4))
                .append(strCell("C4", "명", 2))
                .append(strCell("E4", "5만원권", 3))
                .append(numCell("F4", cc.c50000, 4))
                .append(formulaCell("G4", "F4*50000", v50k, 4))
                .append("</row>\n");

        // Row 5
        s2.append("    <row r=\"5\" ht=\"22\" customHeight=\"1\">")
                .append(strCell("A5", "축의금 장부 총합", 3))
                .append(formulaCell("B5", count > 0 ? "SUM('축의금 명단'!E2:E" + lastDataRow + ")" : "0", totalAmt, 6))
                .append(strCell("C5", "원", 2))
                .append(strCell("E5", "1만원권", 3))
                .append(numCell("F5", cc.c10000, 4))
                .append(formulaCell("G5", "F5*10000", v10k, 4))
                .append("</row>\n");

        // Row 6
        s2.append("    <row r=\"6\" ht=\"22\" customHeight=\"1\">")
                .append(strCell("A6", "1인 평균 금액", 3))
                .append(formulaCell("B6", "IF(B4>0,ROUND(B5/B4,0),0)", avgAmt, 4))
                .append(strCell("C6", "원", 2))
                .append(strCell("E6", "5천원권", 3))
                .append(numCell("F6", cc.c5000, 4))
                .append(formulaCell("G6", "F6*5000", v5k, 4))
                .append("</row>\n");

        // Row 7
        s2.append("    <row r=\"7\" ht=\"22\" customHeight=\"1\">")
                .append(strCell("A7", "확인 필요 건수", 3))
                .append(formulaCell("B7", count > 0 ? "COUNTIF('축의금 명단'!H2:H" + lastDataRow + ",\"확인 필요\")" : "0", reviewCount, reviewCount > 0 ? 9 : 4))
                .append(strCell("C7", "건", 2))
                .append(strCell("E7", "1천원권", 3))
                .append(numCell("F7", cc.c1000, 4))
                .append(formulaCell("G7", "F7*1000", v1k, 4))
                .append("</row>\n");

        // Row 8
        s2.append("    <row r=\"8\" ht=\"22\" customHeight=\"1\">")
                .append(strCell("A8", "방명록 일치 (참석)", 3))
                .append(formulaCell("B8", count > 0 ? "COUNTIF('축의금 명단'!F2:F" + lastDataRow + ",\"참석(일치)\")" : "0", gbMatchedCount, 10))
                .append(strCell("C8", "명", 2))
                .append(strCell("E8", "현금 소계", 5))
                .append(strCell("F8", "", 5))
                .append(formulaCell("G8", "SUM(G4:G7)", cashSubtotal, 6))
                .append("</row>\n");

        // Row 9
        s2.append("    <row r=\"9\" ht=\"22\" customHeight=\"1\">")
                .append(strCell("A9", "방명록 없음 (대리추정)", 3))
                .append(formulaCell("B9", count > 0 ? "COUNTIF('축의금 명단'!F2:F" + lastDataRow + ",\"방명록 없음(대리추정)\")" : "0", gbUnmatchedCount, 4))
                .append(strCell("C9", "명", 2))
                .append(strCell("E9", "수표 / 기타", 3))
                .append(strCell("F9", "직접입력", 2))
                .append(numCell("G9", cc.checkAmt, 4))
                .append("</row>\n");

        // Row 10: Right side 계좌이체
        s2.append("    <row r=\"10\" ht=\"22\" customHeight=\"1\">")
                .append(strCell("E10", "계좌이체 합계", 3))
                .append(strCell("F10", "직접입력", 2))
                .append(numCell("G10", cc.transferAmt, 4))
                .append("</row>\n");

        // Row 11: Left header 구분별 정산, Right 실제 총합
        s2.append("    <row r=\"11\" ht=\"24\" customHeight=\"1\">")
                .append(strCell("A11", "구분별(누구 손님) 정산", 1))
                .append(strCell("B11", "인원 (명)", 1))
                .append(strCell("C11", "합계 (원)", 1))
                .append(strCell("E11", "실제 시재 총합", 5))
                .append(strCell("F11", "", 5))
                .append(formulaCell("G11", "G8+G9+G10", actualTotal, 6))
                .append("</row>\n");

        // Rows 12-16: Groups + Right 장부 총합 & 차액
        for (int i = 0; i < groups.length; i++) {
            int r = 12 + i;
            String g = groups[i];
            long gCnt = 0, gSum = 0;
            for (RowItem it : items) {
                if (g.equals(it.guestGroup)) {
                    gCnt++;
                    gSum += it.amount;
                }
            }
            s2.append("    <row r=\"").append(r).append("\" ht=\"22\" customHeight=\"1\">");
            s2.append(strCell("A" + r, g, 3));
            s2.append(formulaCell("B" + r, count > 0 ? "COUNTIF('축의금 명단'!$B$2:$B$" + lastDataRow + ",A" + r + ")" : "0", gCnt, 2));
            s2.append(formulaCell("C" + r, count > 0 ? "SUMIF('축의금 명단'!$B$2:$B$" + lastDataRow + ",A" + r + ",'축의금 명단'!$E$2:$E$" + lastDataRow + ")" : "0", gSum, 4));
            if (r == 12) {
                s2.append(strCell("E12", "장부 총합", 3))
                        .append(strCell("F12", "", 2))
                        .append(formulaCell("G12", "B5", totalAmt, 4));
            } else if (r == 13) {
                s2.append(strCell("E13", "차액 (실제 - 장부)", 5))
                        .append(strCell("F13", diffAmt == 0 ? "일치" : "확인", diffAmt == 0 ? 10 : 7))
                        .append(formulaCell("G13", "G11-G12", diffAmt, diffAmt == 0 ? 11 : 9));
            }
            s2.append("</row>\n");
        }

        // Row 17: Group Total
        s2.append("    <row r=\"17\" ht=\"24\" customHeight=\"1\">")
                .append(strCell("A17", "구분별 합계", 5))
                .append(formulaCell("B17", "SUM(B12:B16)", count, 5))
                .append(formulaCell("C17", "SUM(C12:C16)", totalAmt, 6))
                .append("</row>\n");

        // Row 19: Denomination breakdown header
        s2.append("    <row r=\"19\" ht=\"24\" customHeight=\"1\">")
                .append(strCell("A19", "금액대별 집계 (원)", 1))
                .append(strCell("B19", "인원 (명)", 1))
                .append(strCell("C19", "소계 (원)", 1))
                .append("</row>\n");

        long knownCountSum = 0;
        long knownAmtSum = 0;
        for (int i = 0; i < denoms.length; i++) {
            int r = 20 + i;
            long amt = denoms[i];
            long cnt = 0;
            for (RowItem it : items) {
                if (it.amount == amt) cnt++;
            }
            long sub = cnt * amt;
            knownCountSum += cnt;
            knownAmtSum += sub;

            s2.append("    <row r=\"").append(r).append("\" ht=\"21\" customHeight=\"1\">");
            s2.append(numCell("A" + r, amt, 4));
            s2.append(formulaCell("B" + r, count > 0 ? "COUNTIF('축의금 명단'!$E$2:$E$" + lastDataRow + ",A" + r + ")" : "0", cnt, 2));
            s2.append(formulaCell("C" + r, "A" + r + "*B" + r, sub, 4));
            s2.append("</row>\n");
        }

        s2.append("    <row r=\"28\" ht=\"21\" customHeight=\"1\">")
                .append(strCell("A28", "기타 금액", 3))
                .append(formulaCell("B28", "B4-SUM(B20:B27)", count - knownCountSum, 2))
                .append(formulaCell("C28", "B5-SUM(C20:C27)", totalAmt - knownAmtSum, 4))
                .append("</row>\n");

        s2.append("    <row r=\"29\" ht=\"25\" customHeight=\"1\">")
                .append(strCell("A29", "검산 합계", 5))
                .append(formulaCell("B29", "SUM(B20:B28)", count, 5))
                .append(formulaCell("C29", "SUM(C20:C28)", totalAmt, 6))
                .append("</row>\n");

        s2.append("  </sheetData>\n");
        s2.append("  <mergeCells count=\"2\"><mergeCell ref=\"A1:C1\"/><mergeCell ref=\"E1:G1\"/></mergeCells>\n");
        s2.append("</worksheet>");

        // ============================================================
        // Sheet 3: 방명록 대조
        // ============================================================
        StringBuilder s3 = new StringBuilder();
        s3.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
        s3.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">\n");
        s3.append("  <sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>\n");
        s3.append("  <cols>\n");
        s3.append("    <col min=\"1\" max=\"1\" width=\"10\" customWidth=\"1\"/>\n");
        s3.append("    <col min=\"2\" max=\"2\" width=\"14\" customWidth=\"1\"/>\n");
        s3.append("    <col min=\"3\" max=\"3\" width=\"22\" customWidth=\"1\"/>\n");
        s3.append("    <col min=\"4\" max=\"4\" width=\"24\" customWidth=\"1\"/>\n");
        s3.append("    <col min=\"5\" max=\"5\" width=\"24\" customWidth=\"1\"/>\n");
        s3.append("    <col min=\"6\" max=\"6\" width=\"20\" customWidth=\"1\"/>\n");
        s3.append("  </cols>\n");
        s3.append("  <sheetData>\n");
        s3.append("    <row r=\"1\" ht=\"26\" customHeight=\"1\">")
                .append(strCell("A1", "순번", 1))
                .append(strCell("B1", "방명록 성함", 1))
                .append(strCell("C1", "소속 / 관계", 1))
                .append(strCell("D1", "봉투 대조 결과", 1))
                .append(strCell("E1", "비고", 1))
                .append(strCell("F1", "원본사진", 1))
                .append("</row>\n");

        for (int i = 0; i < gbCount; i++) {
            GuestbookItem g = guestbook.get(i);
            int r = i + 2;
            boolean hasEnv = envNames.contains(normName(g.name));
            String cached = hasEnv ? "봉투 일치" : "봉투 없음(계좌/동반 확인)";
            String f = count > 0
                    ? "IF(COUNTIF('축의금 명단'!$C$2:$C$" + lastDataRow + ",B" + r + ")>0,\"봉투 일치\",\"봉투 없음(계좌/동반 확인)\")"
                    : "\"봉투 없음(계좌/동반 확인)\"";
            int rowC = hasEnv ? 2 : 7;
            int rowL = hasEnv ? 3 : 8;
            s3.append("    <row r=\"").append(r).append("\" ht=\"21\" customHeight=\"1\">");
            s3.append(numCell("A" + r, g.no, rowC));
            s3.append(strCell("B" + r, g.name, rowL));
            s3.append(strCell("C" + r, g.org, rowL));
            s3.append(formulaStrCell("D" + r, f, cached, hasEnv ? 10 : 7));
            s3.append(strCell("E" + r, g.note, rowL));
            s3.append(strCell("F" + r, g.photoName, rowL));
            s3.append("</row>\n");
        }
        s3.append("  </sheetData>\n");
        s3.append("</worksheet>");

        String stylesXml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">\n"
                + "  <numFmts count=\"1\">\n"
                + "    <numFmt numFmtId=\"164\" formatCode=\"#,##0\"/>\n"
                + "  </numFmts>\n"
                + "  <fonts count=\"5\">\n"
                + "    <font><sz val=\"11\"/><name val=\"Malgun Gothic\"/></font>\n"
                + "    <font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Malgun Gothic\"/></font>\n"
                + "    <font><b/><sz val=\"11\"/><name val=\"Malgun Gothic\"/></font>\n"
                + "    <font><sz val=\"11\"/><color rgb=\"FF92400E\"/><name val=\"Malgun Gothic\"/></font>\n"
                + "    <font><b/><sz val=\"11\"/><color rgb=\"FF166534\"/><name val=\"Malgun Gothic\"/></font>\n"
                + "  </fonts>\n"
                + "  <fills count=\"6\">\n"
                + "    <fill><patternFill patternType=\"none\"/></fill>\n"
                + "    <fill><patternFill patternType=\"gray125\"/></fill>\n"
                + "    <fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF1F4E78\"/></patternFill></fill>\n"
                + "    <fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFEBF1F8\"/></patternFill></fill>\n"
                + "    <fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFFEF3C7\"/></patternFill></fill>\n"
                + "    <fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFDCFCE7\"/></patternFill></fill>\n"
                + "  </fills>\n"
                + "  <borders count=\"2\">\n"
                + "    <border><left/><right/><top/><bottom/><diagonal/></border>\n"
                + "    <border>\n"
                + "      <left style=\"thin\"><color rgb=\"FFD1D5DB\"/></left>\n"
                + "      <right style=\"thin\"><color rgb=\"FFD1D5DB\"/></right>\n"
                + "      <top style=\"thin\"><color rgb=\"FFD1D5DB\"/></top>\n"
                + "      <bottom style=\"thin\"><color rgb=\"FFD1D5DB\"/></bottom>\n"
                + "      <diagonal/>\n"
                + "    </border>\n"
                + "  </borders>\n"
                + "  <cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>\n"
                + "  <cellXfs count=\"12\">\n"
                + "    <xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>\n"
                + "    <xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"0\" fontId=\"2\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"164\" fontId=\"2\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"0\" fontId=\"3\" fillId=\"4\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"0\" fontId=\"3\" fillId=\"4\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"164\" fontId=\"3\" fillId=\"4\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"0\" fontId=\"4\" fillId=\"5\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n"
                + "    <xf numFmtId=\"164\" fontId=\"4\" fillId=\"5\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>\n"
                + "  </cellXfs>\n"
                + "</styleSheet>";

        String contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">\n"
                + "  <Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>\n"
                + "  <Default Extension=\"xml\" ContentType=\"application/xml\"/>\n"
                + "  <Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>\n"
                + "  <Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>\n"
                + "  <Override PartName=\"/xl/worksheets/sheet2.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>\n"
                + "  <Override PartName=\"/xl/worksheets/sheet3.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>\n"
                + "  <Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>\n"
                + "</Types>";

        String rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">\n"
                + "  <Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>\n"
                + "</Relationships>";

        String workbook = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">\n"
                + "  <sheets>\n"
                + "    <sheet name=\"축의금 명단\" sheetId=\"1\" r:id=\"rId1\"/>\n"
                + "    <sheet name=\"요약 정산\" sheetId=\"2\" r:id=\"rId2\"/>\n"
                + "    <sheet name=\"방명록 대조\" sheetId=\"3\" r:id=\"rId3\"/>\n"
                + "  </sheets>\n"
                + "</workbook>";

        String wbRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">\n"
                + "  <Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>\n"
                + "  <Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet2.xml\"/>\n"
                + "  <Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet3.xml\"/>\n"
                + "  <Relationship Id=\"rId4\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>\n"
                + "</Relationships>";

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            writeZipEntry(zos, "[Content_Types].xml", contentTypes);
            writeZipEntry(zos, "_rels/.rels", rels);
            writeZipEntry(zos, "xl/workbook.xml", workbook);
            writeZipEntry(zos, "xl/_rels/workbook.xml.rels", wbRels);
            writeZipEntry(zos, "xl/styles.xml", stylesXml);
            writeZipEntry(zos, "xl/worksheets/sheet1.xml", s1.toString());
            writeZipEntry(zos, "xl/worksheets/sheet2.xml", s2.toString());
            writeZipEntry(zos, "xl/worksheets/sheet3.xml", s3.toString());
        }
        return baos.toByteArray();
    }

    private static void writeZipEntry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    public static void writeSampleToFile(File outFile) throws IOException {
        List<RowItem> samples = new ArrayList<>();
        samples.add(new RowItem(1, "신부 본인", "이영희", "대학 동기", 100000, "", false, "WD_001.jpg"));
        samples.add(new RowItem(2, "신부 본인", "정수진", "직장 동료", 100000, "", false, "WD_001.jpg"));
        samples.add(new RowItem(3, "신부 본인", "김민지", "", 50000, "대리 전달", false, "WD_001.jpg"));
        samples.add(new RowItem(4, "신부 부친", "박성호", "OO건설", 200000, "", false, "WD_002.jpg"));
        samples.add(new RowItem(5, "신부 부친", "최현우", "고교 동창", 150000, "", false, "WD_002.jpg"));
        samples.add(new RowItem(6, "신부 모친", "강미숙", "성당 모임", 100000, "", false, "WD_003.jpg"));
        samples.add(new RowItem(7, "신부 모친", "송하늘", "", 70000, "금액 확인 필요", true, "WD_003.jpg"));
        samples.add(new RowItem(8, "형제·친척", "한도윤", "외삼촌", 500000, "", false, "WD_004.jpg"));
        samples.add(new RowItem(9, "미분류", "윤서연", "", 100000, "계좌이체", false, ""));

        List<GuestbookItem> gb = new ArrayList<>();
        gb.add(new GuestbookItem(1, "이영희", "대학 동기", "", "GB_001.jpg"));
        gb.add(new GuestbookItem(2, "정수진", "직장 동료", "", "GB_001.jpg"));
        gb.add(new GuestbookItem(3, "박성호", "OO건설", "", "GB_001.jpg"));
        gb.add(new GuestbookItem(4, "최현우", "고교 동창", "", "GB_001.jpg"));
        gb.add(new GuestbookItem(5, "강미숙", "성당 모임", "", "GB_001.jpg"));
        gb.add(new GuestbookItem(6, "송하늘", "모친 지인", "", "GB_002.jpg"));
        gb.add(new GuestbookItem(7, "한도윤", "외삼촌", "", "GB_002.jpg"));
        gb.add(new GuestbookItem(8, "오태양", "신부 동창", "계좌이체 확인", "GB_002.jpg"));

        CashCheck cc = new CashCheck();
        cc.c50000 = 24;   // 1,200,000
        cc.c10000 = 7;    //    70,000
        cc.c5000 = 0;
        cc.c1000 = 0;
        cc.checkAmt = 0;
        cc.transferAmt = 100000; // Total = 1,370,000 == Ledger Total!

        byte[] data = buildXlsxBytes("신부측 결혼식 축의금 명단 (샘플)", samples, gb, cc);
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            fos.write(data);
        }
    }

    public static void main(String[] args) throws Exception {
        String out = args.length > 0 ? args[0] : "/home/antigravity/결혼식_축의금_샘플.xlsx";
        writeSampleToFile(new File(out));
        System.out.println("Generated sample Excel: " + out);
    }
}
