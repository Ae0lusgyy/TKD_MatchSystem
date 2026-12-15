package com.tkd.arena;

import com.tkd.arena.core.XlsxCodec;
import com.tkd.arena.core.XlsxCodec.Cell;
import com.tkd.arena.core.XlsxCodec.Row;
import com.tkd.arena.core.XlsxCodec.Sheet;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Builds the roster template, parses imported rosters and exports final competition results. */
final class ExcelService {
    static final String XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    static final String TEMPLATE_FILE_NAME = "比赛名单导入模板.xlsx";

    private ExcelService() {
    }

    static final class RosterParseResult {
        final List<RosterImportRow> entries;
        final int skippedRows;

        RosterParseResult(List<RosterImportRow> entries, int skippedRows) {
            this.entries = entries;
            this.skippedRows = skippedRows;
        }
    }

    static byte[] createRosterTemplate() throws IOException {
        List<Row> rosterRows = new ArrayList<>();
        rosterRows.add(Row.of(Cell.header("序号"), Cell.header("姓名"),
                Cell.header("参赛单位"), Cell.header("竞赛项目")));
        for (int i = 1; i <= 80; i++) {
            rosterRows.add(Row.of(Cell.number(i), Cell.blank(), Cell.blank(), Cell.blank()));
        }
        Sheet roster = new Sheet("比赛名单", rosterRows, new int[]{8, 18, 26, 26});

        List<Row> guideRows = new ArrayList<>();
        guideRows.add(Row.of(Cell.header("比赛名单导入说明"), Cell.header("内容")));
        addGuide(guideRows, "填写位置", "请在“比赛名单”工作表填写，不要修改第一行表头。");
        addGuide(guideRows, "必填字段", "“姓名”必填；“参赛单位”“竞赛项目”可按实际填写，也可稍后在主机修改。");
        addGuide(guideRows, "场次生成", "每一条有效名单按行顺序生成一个待比赛场次，例如场次 001、002……");
        addGuide(guideRows, "重复导入", "已有待赛名单时，导入时可选择“替换待赛名单”或“追加到名单末尾”。");
        addGuide(guideRows, "现场加场", "现场临时增加选手时，在主机选择“新增现场场次”，新场次的姓名、单位和项目为空，可直接输入。");
        addGuide(guideRows, "下一场规则", "点击“下一局”后自动加载下一位待比赛名单；没有待赛名单时进入空白现场场次。");
        Sheet guide = new Sheet("填写说明", guideRows, new int[]{16, 76});
        return XlsxCodec.writeWorkbook(Arrays.asList(roster, guide));
    }

    static RosterParseResult parseRoster(byte[] xlsxBytes) throws IOException {
        List<List<String>> rows = XlsxCodec.readFirstSheet(xlsxBytes);
        int nameColumn = -1;
        int unitColumn = -1;
        int eventColumn = -1;
        int headerRow = -1;
        int scanRows = Math.min(rows.size(), 15);
        for (int r = 0; r < scanRows && headerRow < 0; r++) {
            List<String> row = rows.get(r);
            int rowName = -1;
            int rowUnit = -1;
            int rowEvent = -1;
            for (int c = 0; c < row.size(); c++) {
                String value = normalizeHeader(row.get(c));
                if (isNameHeader(value)) {
                    rowName = c;
                } else if (isUnitHeader(value)) {
                    rowUnit = c;
                } else if (isEventHeader(value)) {
                    rowEvent = c;
                }
            }
            if (rowName >= 0 && rowUnit >= 0 && rowEvent >= 0) {
                nameColumn = rowName;
                unitColumn = rowUnit;
                eventColumn = rowEvent;
                headerRow = r;
            }
        }
        if (headerRow < 0) {
            throw new IOException("未找到完整表头，请使用模板中的“姓名 / 参赛单位 / 竞赛项目”列");
        }

        List<RosterImportRow> entries = new ArrayList<>();
        int skipped = 0;
        for (int r = headerRow + 1; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            String name = cell(row, nameColumn);
            String unit = cell(row, unitColumn);
            String event = cell(row, eventColumn);
            if (name.isEmpty() && unit.isEmpty() && event.isEmpty()) {
                continue;
            }
            if (name.isEmpty()) {
                skipped++;
                continue;
            }
            entries.add(new RosterImportRow(name, unit, event));
        }
        if (entries.isEmpty()) {
            throw new IOException("名单中没有可导入的选手，请至少填写一行“姓名”");
        }
        return new RosterParseResult(entries, skipped);
    }

    static byte[] exportResults(Competition competition) throws IOException {
        List<ContestRecord> records = new ArrayList<>(competition.records);
        Collections.sort(records, Comparator.comparingInt(record -> record.matchNumber));

        List<Row> resultRows = new ArrayList<>();
        List<Cell> headers = new ArrayList<>();
        headers.add(Cell.header("场次"));
        headers.add(Cell.header("姓名"));
        headers.add(Cell.header("参赛单位"));
        headers.add(Cell.header("竞赛项目"));
        headers.add(Cell.header("标准度均分"));
        headers.add(Cell.header("表现力均分"));
        headers.add(Cell.header("最终得分"));
        headers.add(Cell.header("比赛用时"));
        headers.add(Cell.header("设置时长"));
        for (int judge = 1; judge <= 7; judge++) {
            headers.add(Cell.header("J" + judge + "标准度"));
            headers.add(Cell.header("J" + judge + "表现力"));
        }
        headers.add(Cell.header("已提交裁判数"));
        headers.add(Cell.header("记录时间"));
        resultRows.add(new Row(headers));

        SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
        for (ContestRecord record : records) {
            List<Cell> cells = new ArrayList<>();
            cells.add(Cell.number(record.matchNumber));
            cells.add(Cell.text(record.name));
            cells.add(Cell.text(record.unit));
            cells.add(Cell.text(record.event));
            cells.add(Cell.decimal(record.averageStandard));
            cells.add(Cell.decimal(record.averagePresentation));
            cells.add(Cell.decimal(record.finalScore));
            cells.add(Cell.text(formatElapsed(record.elapsedMs)));
            cells.add(Cell.text(formatDuration(record.durationMs)));
            for (int judgeId = 1; judgeId <= 7; judgeId++) {
                ContestRecord.JudgeScore score = findJudge(record, judgeId);
                if (score == null) {
                    cells.add(Cell.blank());
                    cells.add(Cell.blank());
                } else {
                    cells.add(Cell.decimal(score.standardTenths / 10.0));
                    cells.add(Cell.decimal(score.presentationTenths / 10.0));
                }
            }
            cells.add(Cell.number(record.judges.size()));
            cells.add(Cell.text(dateFormat.format(new Date(record.createdAt))));
            resultRows.add(new Row(cells));
        }

        int[] widths = new int[25];
        widths[0] = 9;
        widths[1] = 14;
        widths[2] = 22;
        widths[3] = 22;
        widths[4] = 13;
        widths[5] = 13;
        widths[6] = 13;
        widths[7] = 11;
        widths[8] = 11;
        for (int i = 9; i <= 22; i++) {
            widths[i] = 12;
        }
        widths[23] = 15;
        widths[24] = 21;
        Sheet results = new Sheet("最终成绩", resultRows, widths);

        List<Row> infoRows = new ArrayList<>();
        infoRows.add(Row.of(Cell.header("比赛信息"), Cell.header("内容")));
        infoRows.add(Row.of(Cell.text("比赛名称"), Cell.text(competition.name)));
        infoRows.add(Row.of(Cell.text("比赛类型"), Cell.text(competition.typeLabel())));
        infoRows.add(Row.of(Cell.text("比赛日期"), Cell.text(competition.date)));
        infoRows.add(Row.of(Cell.text("比赛地点"), Cell.text(competition.location)));
        infoRows.add(Row.of(Cell.text("已导出场次"), Cell.number(records.size())));
        infoRows.add(Row.of(Cell.text("名单场次数"), Cell.number(competition.schedule.size())));
        infoRows.add(Row.of(Cell.text("导出时间"),
                Cell.text(dateFormat.format(new Date(System.currentTimeMillis())))));
        infoRows.add(Row.of(Cell.text("计分说明"),
                Cell.text("标准度均分、表现力均分分别保留两位小数后相加得到最终得分。")));
        Sheet info = new Sheet("比赛信息", infoRows, new int[]{16, 72});
        return XlsxCodec.writeWorkbook(Arrays.asList(results, info));
    }

    private static void addGuide(List<Row> rows, String label, String content) {
        rows.add(Row.of(Cell.text(label), Cell.text(content)));
    }

    private static ContestRecord.JudgeScore findJudge(ContestRecord record, int judgeId) {
        for (ContestRecord.JudgeScore score : record.judges) {
            if (score.judgeId == judgeId) {
                return score;
            }
        }
        return null;
    }

    private static String cell(List<String> row, int column) {
        if (row == null || column < 0 || column >= row.size() || row.get(column) == null) {
            return "";
        }
        return row.get(column).trim();
    }

    private static String normalizeHeader(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\uFEFF", "").replace(" ", "").replace("\t", "")
                .replace("：", "").replace(":", "").trim();
    }

    private static boolean isNameHeader(String value) {
        return "姓名".equals(value) || "参赛者姓名".equals(value) || "选手姓名".equals(value)
                || "运动员姓名".equals(value);
    }

    private static boolean isUnitHeader(String value) {
        return "参赛单位".equals(value) || "单位".equals(value) || "代表队".equals(value)
                || "队伍".equals(value);
    }

    private static boolean isEventHeader(String value) {
        return "竞赛项目".equals(value) || "项目".equals(value) || "参赛项目".equals(value);
    }

    private static String formatDuration(long milliseconds) {
        long seconds = Math.max(0L, (milliseconds + 999L) / 1_000L);
        return String.format(Locale.US, "%d:%02d", seconds / 60L, seconds % 60L);
    }

    private static String formatElapsed(long milliseconds) {
        long seconds = Math.max(0L, (milliseconds + 500L) / 1_000L);
        return String.format(Locale.US, "%d:%02d", seconds / 60L, seconds % 60L);
    }
}
