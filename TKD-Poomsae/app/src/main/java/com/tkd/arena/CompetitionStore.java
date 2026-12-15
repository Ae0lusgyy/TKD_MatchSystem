package com.tkd.arena;

import android.content.Context;
import android.content.SharedPreferences;

import com.tkd.arena.core.HostHttpServer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Stores competitions and keeps every contest record embedded under its competition. */
final class CompetitionStore {
    private static final String PREFS = "tkd_competitions_v2";
    private static final String KEY_ITEMS = "competitions";
    private static final String KEY_MIGRATED = "legacy_records_migrated";
    private static final String LEGACY_PREFS = "tkd_records";
    private static final String LEGACY_KEY = "items";
    private static final int MAX_RECORDS_PER_COMPETITION = 500;

    private final Context context;
    private final SharedPreferences preferences;

    CompetitionStore(Context context) {
        this.context = context.getApplicationContext();
        this.preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    List<Competition> load() {
        List<Competition> competitions = parseCompetitions(preferences.getString(KEY_ITEMS, "[]"));
        if (!preferences.getBoolean(KEY_MIGRATED, false)) {
            List<ContestRecord> legacy = loadLegacyRecords();
            if (!legacy.isEmpty()) {
                Competition migrated = buildMigratedCompetition(legacy);
                competitions.add(migrated);
                save(competitions);
            }
            preferences.edit().putBoolean(KEY_MIGRATED, true).apply();
        }
        return competitions;
    }

    Competition findById(long competitionId) {
        for (Competition competition : load()) {
            if (competition.id == competitionId) {
                return competition;
            }
        }
        return null;
    }

    Competition addCompetition(String name, String type, String date, String location) {
        List<Competition> competitions = load();
        long now = System.currentTimeMillis();
        Competition competition = new Competition(now, now, name, normalizeType(type), date, location,
                1, new ArrayList<>(), new ArrayList<>());
        competitions.add(0, competition);
        save(competitions);
        return competition;
    }

    Competition addRecord(long competitionId, ContestRecord record) {
        List<Competition> competitions = load();
        for (Competition competition : competitions) {
            if (competition.id != competitionId) {
                continue;
            }
            ScheduleEntry scheduled = findScheduleEntry(competition, record.matchNumber);
            if (scheduled != null) {
                scheduled.name = record.name;
                scheduled.unit = record.unit;
                scheduled.event = record.event;
            }
            for (int i = competition.records.size() - 1; i >= 0; i--) {
                if (competition.records.get(i).matchNumber == record.matchNumber) {
                    competition.records.remove(i);
                }
            }
            competition.records.add(0, record);
            while (competition.records.size() > MAX_RECORDS_PER_COMPETITION) {
                competition.records.remove(competition.records.size() - 1);
            }
            competition.nextMatchNumber = Math.max(competition.nextMatchNumber, record.matchNumber + 1);
            save(competitions);
            return competition;
        }
        return null;
    }

    Competition deleteRecord(long competitionId, long recordId) {
        List<Competition> competitions = load();
        for (Competition competition : competitions) {
            if (competition.id != competitionId) {
                continue;
            }
            for (int i = competition.records.size() - 1; i >= 0; i--) {
                if (competition.records.get(i).id == recordId) {
                    competition.records.remove(i);
                    break;
                }
            }
            save(competitions);
            return competition;
        }
        return null;
    }

    Competition clearRecords(long competitionId) {
        List<Competition> competitions = load();
        for (Competition competition : competitions) {
            if (competition.id != competitionId) {
                continue;
            }
            // Keep nextMatchNumber so future match numbers are never silently reused after a clear.
            competition.records.clear();
            save(competitions);
            return competition;
        }
        return null;
    }

    boolean deleteCompetition(long competitionId) {
        List<Competition> competitions = load();
        for (int i = 0; i < competitions.size(); i++) {
            if (competitions.get(i).id == competitionId) {
                competitions.remove(i);
                save(competitions);
                return true;
            }
        }
        return false;
    }

    int totalRecordCount() {
        int total = 0;
        for (Competition competition : load()) {
            total += competition.records.size();
        }
        return total;
    }

    Competition importRoster(long competitionId, List<RosterImportRow> rows, boolean replacePending) {
        List<Competition> competitions = load();
        for (Competition competition : competitions) {
            if (competition.id != competitionId) {
                continue;
            }
            if (replacePending) {
                for (int i = competition.schedule.size() - 1; i >= 0; i--) {
                    ScheduleEntry entry = competition.schedule.get(i);
                    if (!isCompleted(competition, entry.matchNumber)) {
                        competition.schedule.remove(i);
                    }
                }
            }
            int start = replacePending
                    ? maxCompletedNumber(competition) + 1
                    : Math.max(competition.nextMatchNumber, maxAllNumber(competition) + 1);
            long baseId = System.currentTimeMillis();
            int offset = 0;
            for (RosterImportRow row : rows) {
                if (row == null || row.name == null || row.name.trim().isEmpty()) {
                    continue;
                }
                int matchNumber = start + offset;
                long entryId = baseId + offset;
                competition.schedule.add(new ScheduleEntry(entryId, matchNumber,
                        row.name.trim(), safe(row.unit), safe(row.event), "import"));
                offset++;
            }
            if (offset == 0) {
                return null;
            }
            int maxNumber = maxAllNumber(competition);
            competition.nextMatchNumber = replacePending
                    ? Math.max(1, maxNumber + 1)
                    : Math.max(competition.nextMatchNumber, start + offset);
            save(competitions);
            return competition;
        }
        return null;
    }

    Competition addOnSiteMatch(long competitionId) {
        List<Competition> competitions = load();
        for (Competition competition : competitions) {
            if (competition.id != competitionId) {
                continue;
            }
            int number = Math.max(competition.nextMatchNumber, maxAllNumber(competition) + 1);
            competition.schedule.add(new ScheduleEntry(System.currentTimeMillis(), number,
                    "", "", "", "onsite"));
            competition.nextMatchNumber = number + 1;
            save(competitions);
            return competition;
        }
        return null;
    }

    Competition deletePendingSchedule(long competitionId, int matchNumber) {
        List<Competition> competitions = load();
        for (Competition competition : competitions) {
            if (competition.id != competitionId) {
                continue;
            }
            if (isCompleted(competition, matchNumber)) {
                return competition;
            }
            for (int i = competition.schedule.size() - 1; i >= 0; i--) {
                if (competition.schedule.get(i).matchNumber == matchNumber) {
                    competition.schedule.remove(i);
                    break;
                }
            }
            save(competitions);
            return competition;
        }
        return null;
    }

    List<ScheduleEntry> scheduleSorted(Competition competition) {
        List<ScheduleEntry> sorted = new ArrayList<>(competition.schedule);
        Collections.sort(sorted, (left, right) -> Integer.compare(left.matchNumber, right.matchNumber));
        return sorted;
    }

    ScheduleEntry findNextPending(Competition competition) {
        ScheduleEntry best = null;
        for (ScheduleEntry entry : competition.schedule) {
            if (isCompleted(competition, entry.matchNumber)) {
                continue;
            }
            if (best == null || entry.matchNumber < best.matchNumber) {
                best = entry;
            }
        }
        return best;
    }

    ScheduleEntry findScheduleEntry(Competition competition, int matchNumber) {
        for (ScheduleEntry entry : competition.schedule) {
            if (entry.matchNumber == matchNumber) {
                return entry;
            }
        }
        return null;
    }

    boolean isCompleted(Competition competition, int matchNumber) {
        for (ContestRecord record : competition.records) {
            if (record.matchNumber == matchNumber) {
                return true;
            }
        }
        return false;
    }

    ContestRecord findRecord(Competition competition, int matchNumber) {
        for (ContestRecord record : competition.records) {
            if (record.matchNumber == matchNumber) {
                return record;
            }
        }
        return null;
    }

    private static int maxCompletedNumber(Competition competition) {
        int max = 0;
        for (ContestRecord record : competition.records) {
            max = Math.max(max, record.matchNumber);
        }
        for (ScheduleEntry entry : competition.schedule) {
            if (isCompletedStatic(competition, entry.matchNumber)) {
                max = Math.max(max, entry.matchNumber);
            }
        }
        return max;
    }

    private static int maxAllNumber(Competition competition) {
        int max = 0;
        for (ContestRecord record : competition.records) {
            max = Math.max(max, record.matchNumber);
        }
        for (ScheduleEntry entry : competition.schedule) {
            max = Math.max(max, entry.matchNumber);
        }
        return max;
    }

    private static boolean isCompletedStatic(Competition competition, int matchNumber) {
        for (ContestRecord record : competition.records) {
            if (record.matchNumber == matchNumber) {
                return true;
            }
        }
        return false;
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private List<Competition> parseCompetitions(String raw) {
        List<Competition> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object != null) {
                    result.add(Competition.fromJson(object));
                }
            }
        } catch (JSONException ignored) {
            // Damaged local storage must never prevent the technical desk from opening.
        }
        return result;
    }

    private void save(List<Competition> competitions) {
        JSONArray array = new JSONArray();
        for (Competition competition : competitions) {
            array.put(competition.toJson());
        }
        preferences.edit().putString(KEY_ITEMS, array.toString()).apply();
    }

    private List<ContestRecord> loadLegacyRecords() {
        SharedPreferences legacyPreferences = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE);
        String raw = legacyPreferences.getString(LEGACY_KEY, "[]");
        List<ContestRecord> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null) {
                    result.add(ContestRecord.fromJson(item));
                }
            }
        } catch (JSONException ignored) {
        }
        return result;
    }

    private Competition buildMigratedCompetition(List<ContestRecord> legacyRecords) {
        int total = legacyRecords.size();
        List<ContestRecord> records = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            ContestRecord old = legacyRecords.get(i);
            int matchNumber = old.matchNumber > 0 ? old.matchNumber : total - i;
            records.add(old.withMatchNumber(matchNumber));
        }
        long newestTime = records.isEmpty() ? System.currentTimeMillis() : records.get(0).createdAt;
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(newestTime));
        long id = Math.max(1L, newestTime);
        return new Competition(id, newestTime, "未归类比赛（历史迁移）", "poomsae", date, "历史数据",
                total + 1, records, new ArrayList<>());
    }

    private static String normalizeType(String type) {
        return "sparring".equals(type) ? "sparring" : "poomsae";
    }
}

final class Competition {
    final long id;
    final long createdAt;
    final String name;
    final String type;
    final String date;
    final String location;
    int nextMatchNumber;
    final List<ContestRecord> records;
    final List<ScheduleEntry> schedule;

    Competition(long id, long createdAt, String name, String type, String date, String location,
                int nextMatchNumber, List<ContestRecord> records, List<ScheduleEntry> schedule) {
        this.id = id;
        this.createdAt = createdAt;
        this.name = name;
        this.type = "sparring".equals(type) ? "sparring" : "poomsae";
        this.date = date;
        this.location = location;
        this.nextMatchNumber = Math.max(1, nextMatchNumber);
        this.records = records;
        this.schedule = schedule;
    }

    boolean isSparring() {
        return "sparring".equals(type);
    }

    String typeLabel() {
        return isSparring() ? "竞技" : "品势";
    }

    JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("id", id);
            object.put("createdAt", createdAt);
            object.put("name", name);
            object.put("type", type);
            object.put("date", date);
            object.put("location", location);
            object.put("nextMatchNumber", nextMatchNumber);
            JSONArray array = new JSONArray();
            for (ContestRecord record : records) {
                array.put(record.toJson());
            }
            object.put("records", array);
            JSONArray scheduledArray = new JSONArray();
            for (ScheduleEntry entry : schedule) {
                scheduledArray.put(entry.toJson());
            }
            object.put("schedule", scheduledArray);
        } catch (JSONException ignored) {
        }
        return object;
    }

    static Competition fromJson(JSONObject object) {
        List<ContestRecord> records = new ArrayList<>();
        JSONArray array = object.optJSONArray("records");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null) {
                    records.add(ContestRecord.fromJson(item));
                }
            }
        }
        List<ScheduleEntry> schedule = new ArrayList<>();
        JSONArray scheduleArray = object.optJSONArray("schedule");
        if (scheduleArray != null) {
            for (int i = 0; i < scheduleArray.length(); i++) {
                JSONObject item = scheduleArray.optJSONObject(i);
                if (item != null) {
                    schedule.add(ScheduleEntry.fromJson(item));
                }
            }
        }
        int next = object.optInt("nextMatchNumber", 1);
        for (ContestRecord record : records) {
            next = Math.max(next, record.matchNumber + 1);
        }
        for (ScheduleEntry entry : schedule) {
            next = Math.max(next, entry.matchNumber + 1);
        }
        return new Competition(object.optLong("id"),
                object.optLong("createdAt"),
                object.optString("name", "未命名比赛"),
                object.optString("type", "poomsae"),
                object.optString("date", ""),
                object.optString("location", ""),
                next,
                records,
                schedule);
    }
}

final class ScheduleEntry {
    final long id;
    final int matchNumber;
    String name;
    String unit;
    String event;
    final String source;

    ScheduleEntry(long id, int matchNumber, String name, String unit, String event, String source) {
        this.id = id;
        this.matchNumber = Math.max(1, matchNumber);
        this.name = name == null ? "" : name;
        this.unit = unit == null ? "" : unit;
        this.event = event == null ? "" : event;
        this.source = "onsite".equals(source) ? "onsite" : "import";
    }

    boolean isOnSite() {
        return "onsite".equals(source);
    }

    JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("id", id);
            object.put("matchNumber", matchNumber);
            object.put("name", name);
            object.put("unit", unit);
            object.put("event", event);
            object.put("source", source);
        } catch (JSONException ignored) {
        }
        return object;
    }

    static ScheduleEntry fromJson(JSONObject object) {
        return new ScheduleEntry(object.optLong("id"),
                object.optInt("matchNumber", 1),
                object.optString("name", ""),
                object.optString("unit", ""),
                object.optString("event", ""),
                object.optString("source", "import"));
    }
}

final class RosterImportRow {
    final String name;
    final String unit;
    final String event;

    RosterImportRow(String name, String unit, String event) {
        this.name = name == null ? "" : name.trim();
        this.unit = unit == null ? "" : unit.trim();
        this.event = event == null ? "" : event.trim();
    }
}

final class ContestRecord {
    final long id;
    final long createdAt;
    final int matchNumber;
    final String name;
    final String unit;
    final String event;
    final long durationMs;
    final long elapsedMs;
    final List<JudgeScore> judges;
    final double averageStandard;
    final double averagePresentation;
    final double finalScore;

    ContestRecord(long id, long createdAt, int matchNumber, String name, String unit, String event,
                  long durationMs, long elapsedMs, List<JudgeScore> judges,
                  double averageStandard, double averagePresentation, double finalScore) {
        this.id = id;
        this.createdAt = createdAt;
        this.matchNumber = Math.max(1, matchNumber);
        this.name = name;
        this.unit = unit;
        this.event = event;
        this.durationMs = durationMs;
        this.elapsedMs = elapsedMs;
        this.judges = Collections.unmodifiableList(new ArrayList<>(judges));
        this.averageStandard = averageStandard;
        this.averagePresentation = averagePresentation;
        this.finalScore = finalScore;
    }

    ContestRecord withMatchNumber(int number) {
        return new ContestRecord(id, createdAt, number, name, unit, event, durationMs, elapsedMs,
                judges, averageStandard, averagePresentation, finalScore);
    }

    JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("id", id);
            object.put("createdAt", createdAt);
            object.put("matchNumber", matchNumber);
            object.put("name", name);
            object.put("unit", unit);
            object.put("event", event);
            object.put("durationMs", durationMs);
            object.put("elapsedMs", elapsedMs);
            object.put("averageStandard", averageStandard);
            object.put("averagePresentation", averagePresentation);
            object.put("finalScore", finalScore);
            JSONArray scores = new JSONArray();
            for (JudgeScore judge : judges) {
                JSONObject score = new JSONObject();
                score.put("judgeId", judge.judgeId);
                score.put("standardTenths", judge.standardTenths);
                score.put("presentationTenths", judge.presentationTenths);
                scores.put(score);
            }
            object.put("judges", scores);
        } catch (JSONException ignored) {
        }
        return object;
    }

    static ContestRecord fromJson(JSONObject object) {
        List<JudgeScore> judges = new ArrayList<>();
        JSONArray scores = object.optJSONArray("judges");
        if (scores != null) {
            for (int i = 0; i < scores.length(); i++) {
                JSONObject score = scores.optJSONObject(i);
                if (score != null) {
                    judges.add(new JudgeScore(score.optInt("judgeId"),
                            score.optInt("standardTenths"), score.optInt("presentationTenths")));
                }
            }
        }
        return new ContestRecord(object.optLong("id"),
                object.optLong("createdAt"),
                object.optInt("matchNumber", 1),
                object.optString("name", ""),
                object.optString("unit", ""),
                object.optString("event", ""),
                object.optLong("durationMs", HostHttpServer.DEFAULT_DURATION_MS),
                object.optLong("elapsedMs", 0L),
                judges,
                object.optDouble("averageStandard", 0.0),
                object.optDouble("averagePresentation", 0.0),
                object.optDouble("finalScore", 0.0));
    }

    static final class JudgeScore {
        final int judgeId;
        final int standardTenths;
        final int presentationTenths;

        JudgeScore(int judgeId, int standardTenths, int presentationTenths) {
            this.judgeId = judgeId;
            this.standardTenths = standardTenths;
            this.presentationTenths = presentationTenths;
        }
    }
}
