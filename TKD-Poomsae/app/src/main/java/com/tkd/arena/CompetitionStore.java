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
                1, new ArrayList<>(), new ArrayList<>(), new SparringSettings(), new ArrayList<>());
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

    Competition addSparringRecord(long competitionId, SparringMatchRecord record) {
        List<Competition> competitions = load();
        for (Competition competition : competitions) {
            if (competition.id != competitionId) {
                continue;
            }
            ScheduleEntry scheduled = findScheduleEntry(competition, record.matchNumber);
            if (scheduled != null) {
                scheduled.name = record.redName;
                scheduled.unit = record.redUnit;
                scheduled.opponentName = record.blueName;
                scheduled.opponentUnit = record.blueUnit;
                scheduled.weightClass = record.weightClass;
                scheduled.stage = record.stage;
            }
            for (int i = competition.sparringRecords.size() - 1; i >= 0; i--) {
                if (competition.sparringRecords.get(i).matchNumber == record.matchNumber) {
                    competition.sparringRecords.remove(i);
                }
            }
            competition.sparringRecords.add(0, record);
            while (competition.sparringRecords.size() > MAX_RECORDS_PER_COMPETITION) {
                competition.sparringRecords.remove(competition.sparringRecords.size() - 1);
            }
            competition.nextMatchNumber = Math.max(competition.nextMatchNumber, record.matchNumber + 1);
            save(competitions);
            return competition;
        }
        return null;
    }

    Competition importSparringRoster(long competitionId, List<SparringImportRow> rows, boolean replacePending) {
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
            for (SparringImportRow row : rows) {
                if (row == null || row.redName.trim().isEmpty() || row.blueName.trim().isEmpty()) {
                    continue;
                }
                int matchNumber = start + offset;
                competition.schedule.add(new ScheduleEntry(baseId + offset, matchNumber,
                        row.redName.trim(), safe(row.redUnit), row.blueName.trim(), safe(row.blueUnit),
                        safe(row.weightClass), safe(row.stage), "", "import"));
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

    Competition updateSparringMatchInfo(long competitionId, SparringSettings settings, int matchNumber,
                                        String redName, String redUnit, String blueName, String blueUnit,
                                        String weightClass, String stage) {
        List<Competition> competitions = load();
        for (Competition competition : competitions) {
            if (competition.id != competitionId) {
                continue;
            }
            competition.sparringSettings = settings == null ? new SparringSettings() : settings;
            ScheduleEntry entry = findScheduleEntry(competition, matchNumber);
            if (entry == null) {
                entry = new ScheduleEntry(System.currentTimeMillis(), matchNumber,
                        safe(redName), safe(redUnit), safe(blueName), safe(blueUnit),
                        safe(weightClass), safe(stage), "", "onsite");
                competition.schedule.add(entry);
            } else {
                entry.name = safe(redName);
                entry.unit = safe(redUnit);
                entry.opponentName = safe(blueName);
                entry.opponentUnit = safe(blueUnit);
                entry.weightClass = safe(weightClass);
                entry.stage = safe(stage);
            }
            competition.nextMatchNumber = Math.max(competition.nextMatchNumber, matchNumber + 1);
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
            for (int i = competition.sparringRecords.size() - 1; i >= 0; i--) {
                if (competition.sparringRecords.get(i).id == recordId) {
                    competition.sparringRecords.remove(i);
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
            competition.sparringRecords.clear();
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
            total += competition.records.size() + competition.sparringRecords.size();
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
        for (SparringMatchRecord record : competition.sparringRecords) {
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

    SparringMatchRecord findSparringRecord(Competition competition, int matchNumber) {
        for (SparringMatchRecord record : competition.sparringRecords) {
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
        for (SparringMatchRecord record : competition.sparringRecords) {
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
        for (SparringMatchRecord record : competition.sparringRecords) {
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
        for (SparringMatchRecord record : competition.sparringRecords) {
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
                total + 1, records, new ArrayList<>(), new SparringSettings(), new ArrayList<>());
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
    SparringSettings sparringSettings;
    final List<SparringMatchRecord> sparringRecords;

    Competition(long id, long createdAt, String name, String type, String date, String location,
                int nextMatchNumber, List<ContestRecord> records, List<ScheduleEntry> schedule,
                SparringSettings sparringSettings, List<SparringMatchRecord> sparringRecords) {
        this.id = id;
        this.createdAt = createdAt;
        this.name = name;
        this.type = "sparring".equals(type) ? "sparring" : "poomsae";
        this.date = date;
        this.location = location;
        this.nextMatchNumber = Math.max(1, nextMatchNumber);
        this.records = records;
        this.schedule = schedule;
        this.sparringSettings = sparringSettings == null ? new SparringSettings() : sparringSettings;
        this.sparringRecords = sparringRecords;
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
            object.put("sparringSettings", this.sparringSettings.toJson());
            JSONArray sparringArray = new JSONArray();
            for (SparringMatchRecord record : sparringRecords) {
                sparringArray.put(record.toJson());
            }
            object.put("sparringRecords", sparringArray);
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
        List<SparringMatchRecord> sparringRecords = new ArrayList<>();
        JSONArray sparringArray = object.optJSONArray("sparringRecords");
        if (sparringArray != null) {
            for (int i = 0; i < sparringArray.length(); i++) {
                JSONObject item = sparringArray.optJSONObject(i);
                if (item != null) {
                    sparringRecords.add(SparringMatchRecord.fromJson(item));
                }
            }
        }
        SparringSettings settings = object.optJSONObject("sparringSettings") == null
                ? new SparringSettings() : SparringSettings.fromJson(object.optJSONObject("sparringSettings"));
        int next = object.optInt("nextMatchNumber", 1);
        for (ContestRecord record : records) {
            next = Math.max(next, record.matchNumber + 1);
        }
        for (SparringMatchRecord record : sparringRecords) {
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
                schedule,
                settings,
                sparringRecords);
    }
}

final class ScheduleEntry {
    final long id;
    final int matchNumber;
    String name;
    String unit;
    String event;
    String opponentName;
    String opponentUnit;
    String weightClass;
    String stage;
    final String source;

    ScheduleEntry(long id, int matchNumber, String name, String unit, String event, String source) {
        this(id, matchNumber, name, unit, "", "", "", "", event, source);
    }

    ScheduleEntry(long id, int matchNumber, String name, String unit,
                  String opponentName, String opponentUnit, String weightClass, String stage,
                  String event, String source) {
        this.id = id;
        this.matchNumber = Math.max(1, matchNumber);
        this.name = name == null ? "" : name;
        this.unit = unit == null ? "" : unit;
        this.opponentName = opponentName == null ? "" : opponentName;
        this.opponentUnit = opponentUnit == null ? "" : opponentUnit;
        this.weightClass = weightClass == null ? "" : weightClass;
        this.stage = stage == null ? "" : stage;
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
            object.put("opponentName", opponentName);
            object.put("opponentUnit", opponentUnit);
            object.put("weightClass", weightClass);
            object.put("stage", stage);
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
                object.optString("opponentName", ""),
                object.optString("opponentUnit", ""),
                object.optString("weightClass", ""),
                object.optString("stage", ""),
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

final class SparringSettings {
    String scoringSystem = "total";
    String mode = "noHead";
    long roundDurationMs = 120_000L;
    int totalRounds = 3;
    long restDurationMs = 60_000L;
    int foulLimit = 10;
    String weightClass = "";
    String stage = "";

    SparringSettings copy() {
        SparringSettings copy = new SparringSettings();
        copy.scoringSystem = scoringSystem;
        copy.mode = mode;
        copy.roundDurationMs = roundDurationMs;
        copy.totalRounds = totalRounds;
        copy.restDurationMs = restDurationMs;
        copy.foulLimit = foulLimit;
        copy.weightClass = weightClass;
        copy.stage = stage;
        return copy;
    }

    void normalize() {
        scoringSystem = "total";
        mode = "noHead";
        roundDurationMs = Math.max(1_000L, Math.min(5_999_000L, roundDurationMs));
        totalRounds = Math.max(1, Math.min(15, totalRounds));
        restDurationMs = Math.max(0L, Math.min(5_999_000L, restDurationMs));
        foulLimit = Math.max(1, Math.min(99, foulLimit));
        weightClass = weightClass == null ? "" : weightClass.trim();
        stage = stage == null ? "" : stage.trim();
    }

    JSONObject toJson() {
        normalize();
        JSONObject object = new JSONObject();
        try {
            object.put("scoringSystem", scoringSystem);
            object.put("mode", mode);
            object.put("roundDurationMs", roundDurationMs);
            object.put("totalRounds", totalRounds);
            object.put("restDurationMs", restDurationMs);
            object.put("foulLimit", foulLimit);
            object.put("weightClass", weightClass);
            object.put("stage", stage);
        } catch (JSONException ignored) {
        }
        return object;
    }

    static SparringSettings fromJson(JSONObject object) {
        SparringSettings settings = new SparringSettings();
        if (object != null) {
            settings.scoringSystem = object.optString("scoringSystem", "total");
            settings.mode = object.optString("mode", "noHead");
            settings.roundDurationMs = object.optLong("roundDurationMs", 120_000L);
            settings.totalRounds = object.optInt("totalRounds", 3);
            settings.restDurationMs = object.optLong("restDurationMs", 60_000L);
            settings.foulLimit = object.optInt("foulLimit", 10);
            settings.weightClass = object.optString("weightClass", "");
            settings.stage = object.optString("stage", "");
        }
        settings.normalize();
        return settings;
    }
}

final class SparringRoundRecord {
    final int roundNumber;
    final int redScore;
    final int blueScore;
    final int redFouls;
    final int blueFouls;
    final int redPlus1;
    final int redPlus2;
    final int redPlus4;
    final int bluePlus1;
    final int bluePlus2;
    final int bluePlus4;

    SparringRoundRecord(int roundNumber, int redScore, int blueScore, int redFouls, int blueFouls,
                        int redPlus1, int redPlus2, int redPlus4,
                        int bluePlus1, int bluePlus2, int bluePlus4) {
        this.roundNumber = roundNumber;
        this.redScore = redScore;
        this.blueScore = blueScore;
        this.redFouls = redFouls;
        this.blueFouls = blueFouls;
        this.redPlus1 = redPlus1;
        this.redPlus2 = redPlus2;
        this.redPlus4 = redPlus4;
        this.bluePlus1 = bluePlus1;
        this.bluePlus2 = bluePlus2;
        this.bluePlus4 = bluePlus4;
    }

    JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("roundNumber", roundNumber);
            object.put("redScore", redScore);
            object.put("blueScore", blueScore);
            object.put("redFouls", redFouls);
            object.put("blueFouls", blueFouls);
            object.put("redPlus1", redPlus1);
            object.put("redPlus2", redPlus2);
            object.put("redPlus4", redPlus4);
            object.put("bluePlus1", bluePlus1);
            object.put("bluePlus2", bluePlus2);
            object.put("bluePlus4", bluePlus4);
        } catch (JSONException ignored) {
        }
        return object;
    }

    static SparringRoundRecord fromJson(JSONObject object) {
        return new SparringRoundRecord(object.optInt("roundNumber", 1),
                object.optInt("redScore", 0), object.optInt("blueScore", 0),
                object.optInt("redFouls", 0), object.optInt("blueFouls", 0),
                object.optInt("redPlus1", 0), object.optInt("redPlus2", 0), object.optInt("redPlus4", 0),
                object.optInt("bluePlus1", 0), object.optInt("bluePlus2", 0), object.optInt("bluePlus4", 0));
    }
}

final class SparringMatchRecord {
    final long id;
    final long createdAt;
    final int matchNumber;
    final String weightClass;
    final String stage;
    final String redName;
    final String redUnit;
    final String blueName;
    final String blueUnit;
    final SparringSettings settings;
    final int redScore;
    final int blueScore;
    final int redFouls;
    final int blueFouls;
    final int redPlus1;
    final int redPlus2;
    final int redPlus4;
    final int bluePlus1;
    final int bluePlus2;
    final int bluePlus4;
    final int finalRound;
    final String winnerSide;
    final String endReason;
    final List<SparringRoundRecord> rounds;

    SparringMatchRecord(long id, long createdAt, int matchNumber, String weightClass, String stage,
                        String redName, String redUnit, String blueName, String blueUnit,
                        SparringSettings settings, int redScore, int blueScore, int redFouls, int blueFouls,
                        int redPlus1, int redPlus2, int redPlus4,
                        int bluePlus1, int bluePlus2, int bluePlus4,
                        int finalRound, String winnerSide, String endReason,
                        List<SparringRoundRecord> rounds) {
        this.id = id;
        this.createdAt = createdAt;
        this.matchNumber = Math.max(1, matchNumber);
        this.weightClass = weightClass == null ? "" : weightClass;
        this.stage = stage == null ? "" : stage;
        this.redName = redName == null ? "" : redName;
        this.redUnit = redUnit == null ? "" : redUnit;
        this.blueName = blueName == null ? "" : blueName;
        this.blueUnit = blueUnit == null ? "" : blueUnit;
        this.settings = settings == null ? new SparringSettings() : settings.copy();
        this.redScore = redScore;
        this.blueScore = blueScore;
        this.redFouls = redFouls;
        this.blueFouls = blueFouls;
        this.redPlus1 = redPlus1;
        this.redPlus2 = redPlus2;
        this.redPlus4 = redPlus4;
        this.bluePlus1 = bluePlus1;
        this.bluePlus2 = bluePlus2;
        this.bluePlus4 = bluePlus4;
        this.finalRound = Math.max(1, finalRound);
        this.winnerSide = winnerSide == null ? "" : winnerSide;
        this.endReason = endReason == null ? "" : endReason;
        this.rounds = Collections.unmodifiableList(new ArrayList<>(rounds));
    }

    JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("id", id);
            object.put("createdAt", createdAt);
            object.put("matchNumber", matchNumber);
            object.put("weightClass", weightClass);
            object.put("stage", stage);
            object.put("redName", redName);
            object.put("redUnit", redUnit);
            object.put("blueName", blueName);
            object.put("blueUnit", blueUnit);
            object.put("settings", settings.toJson());
            object.put("redScore", redScore);
            object.put("blueScore", blueScore);
            object.put("redFouls", redFouls);
            object.put("blueFouls", blueFouls);
            object.put("redPlus1", redPlus1);
            object.put("redPlus2", redPlus2);
            object.put("redPlus4", redPlus4);
            object.put("bluePlus1", bluePlus1);
            object.put("bluePlus2", bluePlus2);
            object.put("bluePlus4", bluePlus4);
            object.put("finalRound", finalRound);
            object.put("winnerSide", winnerSide);
            object.put("endReason", endReason);
            JSONArray array = new JSONArray();
            for (SparringRoundRecord round : rounds) {
                array.put(round.toJson());
            }
            object.put("rounds", array);
        } catch (JSONException ignored) {
        }
        return object;
    }

    static SparringMatchRecord fromJson(JSONObject object) {
        List<SparringRoundRecord> rounds = new ArrayList<>();
        JSONArray array = object.optJSONArray("rounds");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null) {
                    rounds.add(SparringRoundRecord.fromJson(item));
                }
            }
        }
        return new SparringMatchRecord(object.optLong("id"),
                object.optLong("createdAt"),
                object.optInt("matchNumber", 1),
                object.optString("weightClass", ""),
                object.optString("stage", ""),
                object.optString("redName", ""),
                object.optString("redUnit", ""),
                object.optString("blueName", ""),
                object.optString("blueUnit", ""),
                SparringSettings.fromJson(object.optJSONObject("settings")),
                object.optInt("redScore", 0),
                object.optInt("blueScore", 0),
                object.optInt("redFouls", 0),
                object.optInt("blueFouls", 0),
                object.optInt("redPlus1", 0),
                object.optInt("redPlus2", 0),
                object.optInt("redPlus4", 0),
                object.optInt("bluePlus1", 0),
                object.optInt("bluePlus2", 0),
                object.optInt("bluePlus4", 0),
                object.optInt("finalRound", 1),
                object.optString("winnerSide", ""),
                object.optString("endReason", ""),
                rounds);
    }
}

final class SparringImportRow {
    final String redName;
    final String redUnit;
    final String blueName;
    final String blueUnit;
    final String weightClass;
    final String stage;

    SparringImportRow(String redName, String redUnit, String blueName, String blueUnit,
                      String weightClass, String stage) {
        this.redName = redName == null ? "" : redName.trim();
        this.redUnit = redUnit == null ? "" : redUnit.trim();
        this.blueName = blueName == null ? "" : blueName.trim();
        this.blueUnit = blueUnit == null ? "" : blueUnit.trim();
        this.weightClass = weightClass == null ? "" : weightClass.trim();
        this.stage = stage == null ? "" : stage.trim();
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
