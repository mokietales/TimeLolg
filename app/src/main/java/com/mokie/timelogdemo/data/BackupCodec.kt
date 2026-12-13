package com.mokie.timelogdemo.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON backup of the full Room store. Format version is independent of the Room
 * schema version; [SCHEMA_VERSION] must match the DB the snapshot was taken from
 * (or a version we know how to read).
 */
object BackupCodec {
    const val FORMAT = "miaoshi-backup"
    const val FORMAT_VERSION = 1
    const val SCHEMA_VERSION = 7

    data class Snapshot(
        val exportedAtMs: Long,
        val tracks: List<TrackEntity>,
        val inheritance: List<TrackInheritanceEntity>,
        val sessions: List<SessionEntity>,
        val allocations: List<SessionTrackAllocationEntity>,
        val taskLists: List<TaskListEntity>,
        val taskEntries: List<TaskListEntryEntity>,
        val taskTrackStates: List<TaskListTrackStateEntity>
    )

    fun encode(snapshot: Snapshot): String {
        val root = JSONObject()
            .put("format", FORMAT)
            .put("formatVersion", FORMAT_VERSION)
            .put("schemaVersion", SCHEMA_VERSION)
            .put("exportedAtMs", snapshot.exportedAtMs)
            .put("tracks", JSONArray().also { arr ->
                snapshot.tracks.forEach { t ->
                    arr.put(
                        JSONObject()
                            .put("id", t.id)
                            .put("name", t.name)
                            .put("createdAtMs", t.createdAtMs)
                    )
                }
            })
            .put("inheritance", JSONArray().also { arr ->
                snapshot.inheritance.forEach { e ->
                    arr.put(
                        JSONObject()
                            .put("childTrackId", e.childTrackId)
                            .put("parentTrackId", e.parentTrackId)
                    )
                }
            })
            .put("sessions", JSONArray().also { arr ->
                snapshot.sessions.forEach { s ->
                    arr.put(
                        JSONObject()
                            .put("id", s.id)
                            .put("startMs", s.startMs)
                            .put("endMs", s.endMs)
                            .put("note", s.note)
                            .put("createdAtMs", s.createdAtMs)
                            .put("pausedMs", s.pausedMs)
                    )
                }
            })
            .put("allocations", JSONArray().also { arr ->
                snapshot.allocations.forEach { a ->
                    arr.put(
                        JSONObject()
                            .put("sessionId", a.sessionId)
                            .put("trackId", a.trackId)
                            .put("durationMs", a.durationMs)
                    )
                }
            })
            .put("taskLists", JSONArray().also { arr ->
                snapshot.taskLists.forEach { l ->
                    arr.put(
                        JSONObject()
                            .put("id", l.id)
                            .put("name", l.name)
                            .put("createdAtMs", l.createdAtMs)
                            .put("isActive", l.isActive)
                            .put("completedCycles", l.completedCycles)
                    )
                }
            })
            .put("taskEntries", JSONArray().also { arr ->
                snapshot.taskEntries.forEach { e ->
                    arr.put(
                        JSONObject()
                            .put("id", e.id)
                            .put("listId", e.listId)
                            .put("trackId", e.trackId)
                            .put("position", e.position)
                            .put("state", e.state.name)
                    )
                }
            })
            .put("taskTrackStates", JSONArray().also { arr ->
                snapshot.taskTrackStates.forEach { s ->
                    arr.put(
                        JSONObject()
                            .put("listId", s.listId)
                            .put("trackId", s.trackId)
                            .put("skipStreak", s.skipStreak)
                            .put("idle", s.idle)
                    )
                }
            })
        return root.toString(2)
    }

    fun decode(json: String): Snapshot {
        val root = JSONObject(json)
        require(root.getString("format") == FORMAT) { "不是喵时备份文件" }
        require(root.getInt("formatVersion") == FORMAT_VERSION) {
            "备份格式版本不支持（${root.optInt("formatVersion")}）"
        }
        val schema = root.getInt("schemaVersion")
        require(schema == SCHEMA_VERSION) {
            "备份对应数据库版本 $schema，当前应用只支持 $SCHEMA_VERSION"
        }
        return Snapshot(
            exportedAtMs = root.getLong("exportedAtMs"),
            tracks = root.getJSONArray("tracks").mapObjects { o ->
                TrackEntity(
                    id = o.getLong("id"),
                    name = o.getString("name"),
                    createdAtMs = o.getLong("createdAtMs")
                )
            },
            inheritance = root.getJSONArray("inheritance").mapObjects { o ->
                TrackInheritanceEntity(
                    childTrackId = o.getLong("childTrackId"),
                    parentTrackId = o.getLong("parentTrackId")
                )
            },
            sessions = root.getJSONArray("sessions").mapObjects { o ->
                SessionEntity(
                    id = o.getLong("id"),
                    startMs = o.getLong("startMs"),
                    endMs = o.getLong("endMs"),
                    note = o.getString("note"),
                    createdAtMs = o.getLong("createdAtMs"),
                    pausedMs = o.optLong("pausedMs", 0L)
                )
            },
            allocations = root.getJSONArray("allocations").mapObjects { o ->
                SessionTrackAllocationEntity(
                    sessionId = o.getLong("sessionId"),
                    trackId = o.getLong("trackId"),
                    durationMs = o.getLong("durationMs")
                )
            },
            taskLists = root.optJSONArray("taskLists").orEmpty().mapObjects { o ->
                TaskListEntity(
                    id = o.getLong("id"),
                    name = o.getString("name"),
                    createdAtMs = o.getLong("createdAtMs"),
                    isActive = o.getBoolean("isActive"),
                    completedCycles = o.getInt("completedCycles")
                )
            },
            taskEntries = root.optJSONArray("taskEntries").orEmpty().mapObjects { o ->
                TaskListEntryEntity(
                    id = o.getLong("id"),
                    listId = o.getLong("listId"),
                    trackId = o.getLong("trackId"),
                    position = o.getInt("position"),
                    state = TaskEntryState.valueOf(o.getString("state"))
                )
            },
            taskTrackStates = root.optJSONArray("taskTrackStates").orEmpty().mapObjects { o ->
                TaskListTrackStateEntity(
                    listId = o.getLong("listId"),
                    trackId = o.getLong("trackId"),
                    skipStreak = o.getInt("skipStreak"),
                    idle = o.getBoolean("idle")
                )
            }
        )
    }

    private fun JSONArray?.orEmpty(): JSONArray = this ?: JSONArray()

    private fun <T> JSONArray.mapObjects(block: (JSONObject) -> T): List<T> =
        buildList(length()) {
            for (i in 0 until length()) add(block(getJSONObject(i)))
        }
}
