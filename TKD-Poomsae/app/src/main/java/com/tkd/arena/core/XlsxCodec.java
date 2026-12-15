package com.tkd.arena.core;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.xml.parsers.DocumentBuilderFactory;

/** Dependency-free XLSX reader/writer used for roster import, templates and result exports. */
public final class XlsxCodec {
    private static final int MAX_ENTRY_BYTES = 12 * 1024 * 1024;
    private static final int MAX_TOTAL_BYTES = 24 * 1024 * 1024;
    private static final int MAX_ENTRIES = 128;

    private XlsxCodec() {
    }

    public static final class Cell {
        public final String text;
        public final Number number;
        public final int style;

        private Cell(String text, Number number, int style) {
            this.text = text;
            this.number = number;
            this.style = style;
        }

        public static Cell header(String value) {
            return new Cell(value == null ? "" : value, null, 1);
        }

        public static Cell text(String value) {
            return new Cell(value == null ? "" : value, null, 3);
        }

        public static Cell decimal(Number value) {
            return new Cell(null, value, 2);
        }

        public static Cell number(Number value) {
            return new Cell(null, value, 0);
        }

        public static Cell blank() {
            return new Cell("", null, 3);
        }
    }

    public static final class Row {
        public final List<Cell> cells;

        public Row(List<Cell> cells) {
            this.cells = cells == null ? Collections.emptyList() : new ArrayList<>(cells);
        }

        public static Row of(Cell... cells) {
            List<Cell> list = new ArrayList<>();
            Collections.addAll(list, cells);
            return new Row(list);
        }
    }

    public static final class Sheet {
        public final String name;
        public final List<Row> rows;
        public final int[] columnWidths;

        public Sheet(String name, List<Row> rows, int[] columnWidths) {
            this.name = name;
            this.rows = rows == null ? Collections.emptyList() : new ArrayList<>(rows);
            this.columnWidths = columnWidths == null ? new int[0] : columnWidths.clone();
        }
    }

    public static byte[] writeWorkbook(List<Sheet> sheets) throws IOException {
        if (sheets == null || sheets.isEmpty()) {
            throw new IOException("工作簿至少需要一个工作表");
        }
        List<Sheet> safeSheets = new ArrayList<>(sheets);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            Map<String, byte[]> entries = new LinkedHashMap<>();
            entries.put("[Content_Types].xml", contentTypes(safeSheets.size()).getBytes(StandardCharsets.UTF_8));
            entries.put("_rels/.rels", rootRels().getBytes(StandardCharsets.UTF_8));
            entries.put("xl/workbook.xml", workbook(safeSheets).getBytes(StandardCharsets.UTF_8));
            entries.put("xl/_rels/workbook.xml.rels", workbookRels(safeSheets.size()).getBytes(StandardCharsets.UTF_8));
            entries.put("xl/styles.xml", STYLES_XML.getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < safeSheets.size(); i++) {
                entries.put("xl/worksheets/sheet" + (i + 1) + ".xml",
                        worksheet(safeSheets.get(i)).getBytes(StandardCharsets.UTF_8));
            }
            for (Map.Entry<String, byte[]> item : entries.entrySet()) {
                ZipEntry entry = new ZipEntry(item.getKey());
                entry.setTime(315532800000L);
                zip.putNextEntry(entry);
                zip.write(item.getValue());
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }

    /** Reads the first worksheet of an .xlsx file into rows of trimmed cell strings. */
    public static List<List<String>> readFirstSheet(byte[] xlsxBytes) throws IOException {
        if (xlsxBytes == null || xlsxBytes.length == 0) {
            throw new IOException("Excel 文件为空");
        }
        Map<String, byte[]> entries = unzip(xlsxBytes);
        byte[] workbookBytes = entries.get("xl/workbook.xml");
        byte[] workbookRelsBytes = entries.get("xl/_rels/workbook.xml.rels");
        if (workbookBytes == null || workbookRelsBytes == null) {
            throw new IOException("不是有效的 .xlsx 工作簿");
        }

        String firstSheetPath = resolveFirstSheetPath(parseXml(workbookBytes), parseXml(workbookRelsBytes), entries);
        byte[] sheetBytes = entries.get(firstSheetPath);
        if (sheetBytes == null) {
            throw new IOException("未找到第一个工作表");
        }
        List<String> sharedStrings = readSharedStrings(entries.get("xl/sharedStrings.xml"));
        return readWorksheet(parseXml(sheetBytes), sharedStrings);
    }

    private static Map<String, byte[]> unzip(byte[] xlsxBytes) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        int count = 0;
        int total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(xlsxBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            byte[] buffer = new byte[8_192];
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zip.closeEntry();
                    continue;
                }
                if (++count > MAX_ENTRIES) {
                    throw new IOException("Excel 文件包含过多条目");
                }
                ByteArrayOutputStream item = new ByteArrayOutputStream();
                int read;
                int itemTotal = 0;
                while ((read = zip.read(buffer)) >= 0) {
                    itemTotal += read;
                    total += read;
                    if (itemTotal > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                        throw new IOException("Excel 文件过大");
                    }
                    item.write(buffer, 0, read);
                }
                entries.put(entry.getName().replace('\\', '/'), item.toByteArray());
                zip.closeEntry();
            }
        }
        if (entries.isEmpty()) {
            throw new IOException("不是有效的 .xlsx 文件");
        }
        return entries;
    }

    private static String resolveFirstSheetPath(Document workbook, Document rels, Map<String, byte[]> entries) {
        String relationId = null;
        NodeList sheets = workbook.getElementsByTagNameNS("*", "sheet");
        if (sheets.getLength() > 0) {
            Element first = (Element) sheets.item(0);
            relationId = first.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
            if (relationId == null || relationId.isEmpty()) {
                relationId = first.getAttribute("r:id");
            }
        }
        if (relationId == null || relationId.isEmpty()) {
            return "xl/worksheets/sheet1.xml";
        }
        NodeList relationships = rels.getElementsByTagNameNS("*", "Relationship");
        for (int i = 0; i < relationships.getLength(); i++) {
            Element relationship = (Element) relationships.item(i);
            if (!relationId.equals(relationship.getAttribute("Id"))) {
                continue;
            }
            String target = relationship.getAttribute("Target");
            if (target == null || target.isEmpty()) {
                continue;
            }
            target = target.replace('\\', '/');
            if (target.startsWith("/")) {
                return target.substring(1);
            }
            while (target.startsWith("../")) {
                target = target.substring(3);
            }
            return target.startsWith("xl/") ? target : "xl/" + target;
        }
        return "xl/worksheets/sheet1.xml";
    }

    private static List<String> readSharedStrings(byte[] bytes) throws IOException {
        if (bytes == null) {
            return Collections.emptyList();
        }
        Document document = parseXml(bytes);
        List<String> strings = new ArrayList<>();
        NodeList items = document.getElementsByTagNameNS("*", "si");
        for (int i = 0; i < items.getLength(); i++) {
            strings.add(collectText((Element) items.item(i)));
        }
        return strings;
    }

    private static List<List<String>> readWorksheet(Document document, List<String> sharedStrings) {
        List<List<String>> rows = new ArrayList<>();
        NodeList rowNodes = document.getElementsByTagNameNS("*", "row");
        for (int r = 0; r < rowNodes.getLength(); r++) {
            Element rowElement = (Element) rowNodes.item(r);
            List<String> cells = new ArrayList<>();
            int fallbackColumn = 0;
            NodeList cellNodes = rowElement.getElementsByTagNameNS("*", "c");
            for (int c = 0; c < cellNodes.getLength(); c++) {
                Element cell = (Element) cellNodes.item(c);
                int column = columnIndex(cell.getAttribute("r"));
                if (column < 0) {
                    column = fallbackColumn;
                }
                fallbackColumn = column + 1;
                while (cells.size() <= column) {
                    cells.add("");
                }
                cells.set(column, readCell(cell, sharedStrings));
            }
            rows.add(cells);
        }
        return rows;
    }

    private static String readCell(Element cell, List<String> sharedStrings) {
        String type = cell.getAttribute("t");
        if ("inlineStr".equals(type)) {
            NodeList inline = cell.getElementsByTagNameNS("*", "is");
            if (inline.getLength() > 0) {
                return collectText((Element) inline.item(0)).trim();
            }
            return "";
        }
        String value = childValue(cell, "v");
        if ("s".equals(type)) {
            try {
                int index = Integer.parseInt(value.trim());
                return index >= 0 && index < sharedStrings.size() ? sharedStrings.get(index).trim() : "";
            } catch (NumberFormatException e) {
                return "";
            }
        }
        if ("b".equals(type)) {
            return "1".equals(value.trim()) ? "TRUE" : "FALSE";
        }
        return value == null ? "" : value.trim();
    }

    private static String collectText(Element element) {
        StringBuilder text = new StringBuilder();
        NodeList nodes = element.getElementsByTagNameNS("*", "t");
        for (int i = 0; i < nodes.getLength(); i++) {
            text.append(nodes.item(i).getTextContent());
        }
        return text.toString();
    }

    private static String childValue(Element parent, String localName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE
                    && (localName.equals(child.getLocalName()) || localName.equals(child.getNodeName()))) {
                return child.getTextContent();
            }
        }
        return "";
    }

    private static int columnIndex(String reference) {
        if (reference == null || reference.isEmpty()) {
            return -1;
        }
        int result = 0;
        int letters = 0;
        for (int i = 0; i < reference.length(); i++) {
            char c = Character.toUpperCase(reference.charAt(i));
            if (c < 'A' || c > 'Z') {
                break;
            }
            result = result * 26 + (c - 'A' + 1);
            letters++;
        }
        return letters == 0 ? -1 : result - 1;
    }

    private static Document parseXml(byte[] xml) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            try {
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignored) {
            }
            try {
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            } catch (Exception ignored) {
            }
            try {
                factory.setXIncludeAware(false);
                factory.setExpandEntityReferences(false);
            } catch (Exception ignored) {
            }
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new IOException("Excel 内部 XML 无法解析", e);
        }
    }

    private static String worksheet(Sheet sheet) {
        StringBuilder xml = new StringBuilder(16_384);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        xml.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        xml.append("<sheetViews><sheetView workbookViewId=\"0\" showGridLines=\"0\"/></sheetViews>");
        if (sheet.columnWidths.length > 0) {
            xml.append("<cols>");
            for (int i = 0; i < sheet.columnWidths.length; i++) {
                int width = Math.max(6, sheet.columnWidths[i]);
                xml.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1)
                        .append("\" width=\"").append(width).append("\" customWidth=\"1\"/>");
            }
            xml.append("</cols>");
        }
        xml.append("<sheetData>");
        for (int r = 0; r < sheet.rows.size(); r++) {
            Row row = sheet.rows.get(r);
            int rowNumber = r + 1;
            boolean hasContent = false;
            for (Cell cell : row.cells) {
                if ((cell.text != null && !cell.text.isEmpty()) || cell.number != null) {
                    hasContent = true;
                    break;
                }
            }
            if (!hasContent && r > 100) {
                continue;
            }
            xml.append("<row r=\"").append(rowNumber).append("\"");
            if (r == 0) {
                xml.append(" ht=\"26\" customHeight=\"1\"");
            } else if (hasContent) {
                xml.append(" ht=\"22\" customHeight=\"1\"");
            }
            xml.append(">");
            for (int c = 0; c < row.cells.size(); c++) {
                Cell cell = row.cells.get(c);
                if ((cell.text == null || cell.text.isEmpty()) && cell.number == null) {
                    continue;
                }
                String ref = columnName(c) + rowNumber;
                xml.append("<c r=\"").append(ref).append("\"");
                if (cell.style != 0) {
                    xml.append(" s=\"").append(cell.style).append("\"");
                }
                if (cell.number != null) {
                    xml.append("><v>").append(formatNumber(cell.number)).append("</v></c>");
                } else {
                    xml.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                            .append(escapeXml(cell.text)).append("</t></is></c>");
                }
            }
            xml.append("</row>");
        }
        xml.append("</sheetData></worksheet>");
        return xml.toString();
    }

    private static String formatNumber(Number number) {
        double value = number.doubleValue();
        if (value == Math.rint(value)) {
            return Long.toString((long) value);
        }
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static String columnName(int index) {
        StringBuilder name = new StringBuilder();
        int value = index + 1;
        while (value > 0) {
            int remainder = (value - 1) % 26;
            name.insert(0, (char) ('A' + remainder));
            value = (value - 1) / 26;
        }
        return name.toString();
    }

    private static String workbook(List<Sheet> sheets) {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        xml.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ")
                .append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
                .append("<bookViews><workbookView/></bookViews><sheets>");
        for (int i = 0; i < sheets.size(); i++) {
            xml.append("<sheet name=\"").append(escapeXml(safeSheetName(sheets.get(i).name)))
                    .append("\" sheetId=\"").append(i + 1).append("\" r:id=\"rId").append(i + 1).append("\"/>");
        }
        xml.append("</sheets></workbook>");
        return xml.toString();
    }

    private static String safeSheetName(String name) {
        String value = name == null || name.trim().isEmpty() ? "Sheet" : name.trim();
        value = value.replaceAll("[\\\\/*?:\\[\\]]", "_");
        return value.length() > 31 ? value.substring(0, 31) : value;
    }

    private static String workbookRels(int sheetCount) {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (int i = 1; i <= sheetCount; i++) {
            xml.append("<Relationship Id=\"rId").append(i)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                    .append(i).append(".xml\"/>");
        }
        xml.append("<Relationship Id=\"rId").append(sheetCount + 1)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        xml.append("</Relationships>");
        return xml.toString();
    }

    private static String rootRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>";
    }

    private static String contentTypes(int sheetCount) {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
                .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
                .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
                .append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
                .append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        for (int i = 1; i <= sheetCount; i++) {
            xml.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        }
        xml.append("</Types>");
        return xml.toString();
    }

    private static String escapeXml(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&': out.append("&amp;"); break;
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '"': out.append("&quot;"); break;
                case '\'': out.append("&apos;"); break;
                default:
                    if (c >= 0x20 || c == '\n' || c == '\r' || c == '\t') {
                        out.append(c);
                    }
            }
        }
        return out.toString();
    }

    private static final String STYLES_XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
            + "<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"0.00\"/></numFmts>"
            + "<fonts count=\"3\">"
            + "<font><sz val=\"11\"/><name val=\"Microsoft YaHei\"/></font>"
            + "<font><b/><color rgb=\"FFFFFFFF\"/><sz val=\"11\"/><name val=\"Microsoft YaHei\"/></font>"
            + "<font><b/><color rgb=\"FF0B2545\"/><sz val=\"14\"/><name val=\"Microsoft YaHei\"/></font>"
            + "</fonts>"
            + "<fills count=\"4\">"
            + "<fill><patternFill patternType=\"none\"/></fill>"
            + "<fill><patternFill patternType=\"gray125\"/></fill>"
            + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF1677D2\"/><bgColor indexed=\"64\"/></patternFill></fill>"
            + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFEAF3FC\"/><bgColor indexed=\"64\"/></patternFill></fill>"
            + "</fills>"
            + "<borders count=\"2\"><border/><border>"
            + "<left style=\"thin\"><color rgb=\"FFB8C7D9\"/></left>"
            + "<right style=\"thin\"><color rgb=\"FFB8C7D9\"/></right>"
            + "<top style=\"thin\"><color rgb=\"FFB8C7D9\"/></top>"
            + "<bottom style=\"thin\"><color rgb=\"FFB8C7D9\"/></bottom><diagonal/>"
            + "</border></borders>"
            + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
            + "<cellXfs count=\"5\">"
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\"><alignment vertical=\"center\"/></xf>"
            + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
            + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>"
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\" wrapText=\"1\"/></xf>"
            + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\"/></xf>"
            + "</cellXfs>"
            + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
            + "</styleSheet>";
}
