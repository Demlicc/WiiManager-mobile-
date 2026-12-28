package com.example.cloud

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists user-configured Cloud SAF folders and NAS/Server entries (WebDAV HTTPS & FTP)
 * in app-private SharedPreferences. Passwords are never written to logs.
 */
class CloudNasPreferences(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val _servers = MutableStateFlow(readServers())
    val serversFlow: StateFlow<List<SavedCloudServer>> = _servers.asStateFlow()

    private val _safFolders = MutableStateFlow(readSafFolders())
    val safFoldersFlow: StateFlow<List<LinkedCloudSafFolder>> = _safFolders.asStateFlow()

    fun upsertServer(server: SavedCloudServer) {
        val updated = _servers.value.filterNot { it.id == server.id } + server
        writeServers(updated)
        _servers.value = updated
    }

    fun deleteServer(serverId: String) {
        val updated = _servers.value.filterNot { it.id == serverId }
        writeServers(updated)
        _servers.value = updated
    }

    fun upsertSafFolder(folder: LinkedCloudSafFolder) {
        val updated = _safFolders.value.filterNot {
            it.id == folder.id || it.treeUriString == folder.treeUriString
        } + folder
        writeSafFolders(updated)
        _safFolders.value = updated
    }

    fun deleteSafFolder(folderId: String) {
        val updated = _safFolders.value.filterNot { it.id == folderId }
        writeSafFolders(updated)
        _safFolders.value = updated
    }

    private fun readServers(): List<SavedCloudServer> {
        val raw = prefs.getString(KEY_SERVERS_JSON, null)?.trim().orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val id = obj.optString("id").trim()
                val name = obj.optString("name").trim()
                val host = obj.optString("hostOrUrl").trim()
                if (id.isBlank() || host.isBlank()) return@mapNotNull null
                val protocol = CloudServerProtocol.fromStored(obj.optString("protocol"))
                val port = obj.optInt("port", protocol.defaultPort)
                    .takeIf { it in 1..65535 } ?: protocol.defaultPort
                SavedCloudServer(
                    id = id,
                    name = name.ifBlank { host },
                    protocol = protocol,
                    hostOrUrl = host,
                    port = port,
                    username = obj.optString("username", ""),
                    password = obj.optString("password", ""),
                    startPath = obj.optString("startPath", "/").ifBlank { "/" },
                    passiveMode = obj.optBoolean("passiveMode", true)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeServers(servers: List<SavedCloudServer>) {
        val arr = JSONArray()
        for (s in servers) {
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("protocol", s.protocol.name)
                    put("hostOrUrl", s.hostOrUrl)
                    put("port", s.port)
                    put("username", s.username)
                    put("password", s.password)
                    put("startPath", s.startPath)
                    put("passiveMode", s.passiveMode)
                }
            )
        }
        prefs.edit().putString(KEY_SERVERS_JSON, arr.toString()).apply()
    }

    private fun readSafFolders(): List<LinkedCloudSafFolder> {
        val raw = prefs.getString(KEY_SAF_FOLDERS_JSON, null)?.trim().orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val id = obj.optString("id").trim()
                val uri = obj.optString("treeUriString").trim()
                if (id.isBlank() || uri.isBlank()) return@mapNotNull null
                LinkedCloudSafFolder(
                    id = id,
                    displayName = obj.optString("displayName").ifBlank { "Cloud Folder" },
                    treeUriString = uri
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeSafFolders(folders: List<LinkedCloudSafFolder>) {
        val arr = JSONArray()
        for (f in folders) {
            arr.put(
                JSONObject().apply {
                    put("id", f.id)
                    put("displayName", f.displayName)
                    put("treeUriString", f.treeUriString)
                }
            )
        }
        prefs.edit().putString(KEY_SAF_FOLDERS_JSON, arr.toString()).apply()
    }

    companion object {
        const val PREFS_NAME = "wii_manager_cloud_nas_prefs"
        private const val KEY_SERVERS_JSON = "saved_cloud_servers_v1"
        private const val KEY_SAF_FOLDERS_JSON = "linked_saf_cloud_folders_v1"
    }
}
