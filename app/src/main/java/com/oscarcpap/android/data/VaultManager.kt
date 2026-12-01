package com.oscarcpap.android.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.oscarcpap.android.nativebridge.OscarNativeBridge
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class VaultManager(private val context: Context) {
    private val vaultRoot = File(context.filesDir, "cpap_vault").apply { mkdirs() }
    private val indexFile = File(vaultRoot, "vault_index.json")

    fun loadSavedIndex(): List<NightSummary> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText())
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                NightSummary(
                    id = o.getString("id"),
                    dateLabel = o.getString("dateLabel"),
                    folderPath = o.getString("folderPath"),
                    isSingleFile = o.optBoolean("isSingleFile", false),
                    isRealData = o.optBoolean("isRealData", true),
                    demoOffset = o.optInt("demoOffset", 0),
                    ahi = o.optDouble("ahi", 0.0).toFloat(),
                    oai = o.optDouble("oai", 0.0).toFloat(),
                    cai = o.optDouble("cai", 0.0).toFloat(),
                    hi = o.optDouble("hi", 0.0).toFloat(),
                    hours = o.optDouble("hours", 0.0).toFloat(),
                    press95 = o.optDouble("press95", 0.0).toFloat(),
                    leak95 = o.optDouble("leak95", 0.0).toFloat(),
                    score = o.optInt("score", 80)
                )
            }.filter { File(it.folderPath).exists() }
        }.getOrDefault(emptyList())
    }

    private fun saveIndex(list: List<NightSummary>) {
        val arr = JSONArray()
        for (n in list.filter { it.isRealData }) {
            val o = JSONObject()
            o.put("id", n.id)
            o.put("dateLabel", n.dateLabel)
            o.put("folderPath", n.folderPath)
            o.put("isSingleFile", n.isSingleFile)
            o.put("isRealData", true)
            o.put("demoOffset", 0)
            o.put("ahi", n.ahi.toDouble())
            o.put("oai", n.oai.toDouble())
            o.put("cai", n.cai.toDouble())
            o.put("hi", n.hi.toDouble())
            o.put("hours", n.hours.toDouble())
            o.put("press95", n.press95.toDouble())
            o.put("leak95", n.leak95.toDouble())
            o.put("score", n.score)
            arr.put(o)
        }
        indexFile.writeText(arr.toString())
    }

    fun buildDemoHistory(): List<NightSummary> {
        val list = ArrayList<NightSummary>(14)
        for (offset in 13 downTo 0) {
            OscarNativeBridge.nativeGenerateDemoNight(offset)
            val meta = SessionMetadata.fromJson(OscarNativeBridge.nativeGetSessionJson())
            list.add(
                NightSummary(
                    id = meta.id,
                    dateLabel = meta.startDate.takeLast(5),
                    folderPath = "",
                    isSingleFile = false,
                    isRealData = false,
                    demoOffset = offset,
                    ahi = meta.ahi,
                    oai = meta.oai,
                    cai = meta.cai,
                    hi = meta.hi,
                    hours = meta.hours,
                    press95 = meta.press95,
                    leak95 = meta.leak95,
                    score = meta.score
                )
            )
        }
        return list
    }

    fun openNight(summary: NightSummary): SessionMetadata? {
        val ok = if (!summary.isRealData) {
            OscarNativeBridge.nativeGenerateDemoNight(summary.demoOffset)
        } else if (summary.isSingleFile) {
            OscarNativeBridge.nativeLoadSingleEdf(summary.folderPath, summary.dateLabel)
        } else {
            OscarNativeBridge.nativeLoadNightDirectory(summary.folderPath, summary.dateLabel)
        }
        if (!ok) return null
        return SessionMetadata.fromJson(OscarNativeBridge.nativeGetSessionJson())
    }

    fun importSingleEdf(uri: Uri): Pair<SessionMetadata, List<NightSummary>> {
        val doc = DocumentFile.fromSingleUri(context, uri)
        val rawName = doc?.name ?: "sesion_${System.currentTimeMillis()}.edf"
        val safeName = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val singleDir = File(vaultRoot, "single_files").apply { mkdirs() }
        val target = File(singleDir, safeName)

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(target).use { output ->
                input.copyTo(output, 65536)
            }
        } ?: error("No se pudo leer el archivo seleccionado")

        val ok = OscarNativeBridge.nativeLoadSingleEdf(target.absolutePath, safeName)
        require(ok) { "Formato EDF no soportado o archivo corrupto" }
        val meta = SessionMetadata.fromJson(OscarNativeBridge.nativeGetSessionJson())

        val summary = NightSummary(
            id = "file_$safeName",
            dateLabel = meta.startDate.ifBlank { safeName.take(10) },
            folderPath = target.absolutePath,
            isSingleFile = true,
            isRealData = true,
            demoOffset = 0,
            ahi = meta.ahi,
            oai = meta.oai,
            cai = meta.cai,
            hi = meta.hi,
            hours = meta.hours,
            press95 = meta.press95,
            leak95 = meta.leak95,
            score = meta.score
        )

        val current = loadSavedIndex().filterNot { it.id == summary.id } + summary
        saveIndex(current)
        return meta to current
    }

    fun syncSdFolder(
        treeUri: Uri,
        onProgress: (String) -> Unit
    ): Pair<SessionMetadata, List<NightSummary>> {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("No se pudo abrir la carpeta seleccionada")

        // Detectar si el usuario eligio la raiz de la SD (que contiene DATALOG) o directamente DATALOG/fecha
        val datalogDir = root.findFile("DATALOG")?.takeIf { it.isDirectory } ?: root
        val nightFolders = ArrayList<Pair<String, DocumentFile>>()

        val children = datalogDir.listFiles()
        val directEdfs = children.filter { it.isFile && (it.name?.endsWith(".edf", true) == true) }
        if (directEdfs.isNotEmpty()) {
            nightFolders.add((datalogDir.name ?: "SD_Night") to datalogDir)
        } else {
            children
                .filter { it.isDirectory }
                .sortedByDescending { it.name ?: "" }
                .take(30) // Sincronizar las 30 noches mas recientes para maxima velocidad
                .forEach { dir ->
                    nightFolders.add((dir.name ?: "Noche") to dir)
                }
        }

        require(nightFolders.isNotEmpty()) { "No se encontraron carpetas de noches ni archivos .edf" }

        val existingMap = loadSavedIndex().associateBy { it.id }.toMutableMap()
        val orderedNights = nightFolders.reversed() // Cronologico
        var syncedFilesCount = 0

        for ((idx, pair) in orderedNights.withIndex()) {
            val (folderName, docDir) = pair
            onProgress("Sincronizando ${idx + 1}/${orderedNights.size}: $folderName...")
            val safeFolder = folderName.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val localDir = File(vaultRoot, "nights/$safeFolder").apply { mkdirs() }

            var copiedOrChanged = false
            val edfs = docDir.listFiles().filter {
                it.isFile && (it.name?.endsWith(".edf", true) == true)
            }
            if (edfs.isEmpty()) continue

            for (edf in edfs) {
                val fName = edf.name ?: continue
                val dest = File(localDir, fName)
                if (!dest.exists() || (edf.length() > 0L && dest.length() != edf.length())) {
                    context.contentResolver.openInputStream(edf.uri)?.use { inp ->
                        FileOutputStream(dest).use { out -> inp.copyTo(out, 65536) }
                    }
                    copiedOrChanged = true
                    syncedFilesCount++
                }
            }

            val nightId = "night_$safeFolder"
            if (copiedOrChanged || !existingMap.containsKey(nightId)) {
                if (OscarNativeBridge.nativeLoadNightDirectory(localDir.absolutePath, formatNightLabel(folderName))) {
                    val m = SessionMetadata.fromJson(OscarNativeBridge.nativeGetSessionJson())
                    existingMap[nightId] = NightSummary(
                        id = nightId,
                        dateLabel = formatNightLabel(folderName),
                        folderPath = localDir.absolutePath,
                        isSingleFile = false,
                        isRealData = true,
                        demoOffset = 0,
                        ahi = m.ahi,
                        oai = m.oai,
                        cai = m.cai,
                        hi = m.hi,
                        hours = m.hours,
                        press95 = m.press95,
                        leak95 = m.leak95,
                        score = m.score
                    )
                }
            }
        }

        val sortedList = existingMap.values.sortedBy { it.id }
        require(sortedList.isNotEmpty()) { "No se pudieron indexar noches validas desde la carpeta" }
        saveIndex(sortedList)

        val latest = sortedList.last()
        val latestMeta = openNight(latest) ?: error("Error al abrir la ultima noche sincronizada")
        return latestMeta to sortedList
    }

    private fun formatNightLabel(raw: String): String {
        return if (raw.length == 8 && raw.all { it.isDigit() }) {
            "${raw.substring(0, 4)}-${raw.substring(4, 6)}-${raw.substring(6, 8)}"
        } else raw
    }
}