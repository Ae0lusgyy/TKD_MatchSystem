package com.tkd.arena;

import android.content.Context;
import android.content.SharedPreferences;

import com.tkd.arena.core.HostHttpServer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Persists completed poomsae rounds locally on the technical desk device. */
final class RecordStore {
    private static final String PREFS = "tkd_records";
    private static final String KEY_ITEMS = "items";
    private static final int MAX_RECORDS = 500;

    private final SharedPreferences preferences;

    RecordStore(Context context) {
        preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    List<ContestRecord> load() {
        String raw = preferences.getString(KEY_ITEMS, "[]");
        List<ContestRecord> records = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null) {
                    records.add(ContestRecord.fromJson(item));
                }
            }
        } catch (JSONException ignored) {
            // A damaged local record should not prevent the technical desk from starting.
        }
        return records;
    }

    void add(ContestRecord record) {
        List<ContestRecord> records = load();
        records.add(0, record);
        while (records.size() > MAX_RECORDS) {
            records.remove(records.size() - 1);
        }
        save(records);
    }

    void clear() {
        preferences.edit().putString(KEY_ITEMS, "[]").apply();
    }

    private void save(List<ContestRecord> records) {
        JSONArray array = new JSONArray();
        for (ContestRecord record : records) {
            array.put(record.toJson());
        }
        preferences.edit().putString(KEY_ITEMS, array.toString()).apply();
    }
}

final class ContestRecord {
    final long id;
    final long createdAt;
    final String name;
    final String unit;
    final String event;
    final long durationMs;
    final long elapsedMs;
    final List<JudgeScore> judges;
    final double averageStandard;
    final double averagePresentation;
    final double finalScore;

    ContestRecord(long id, long createdAt, String name, String unit, String event,
                  long durationMs, long elapsedMs, List<JudgeScore> judges,
                  double averageStandard, double averagePresentation, double finalScore) {
        this.id = id;
        this.createdAt = createdAt;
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

    JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("id", id);
            object.put("createdAt", createdAt);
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

