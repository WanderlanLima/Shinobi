package com.example.importer

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.Collections
import java.util.zip.ZipInputStream

/** Um arquivo escolhido pelo usuário (solto ou dentro de uma pasta). */
class ImportSource(val path: String, val open: () -> InputStream?)

/**
 * Monta a árvore de arquivos a importar: copia os arquivos soltos e extrai ZIPs inteiros,
 * divididos (.zip.001, .zip.t0.001, .zip.part1) e ZIPs dentro de ZIPs.
 * Sem dependências de Android para poder ser testado isoladamente.
 */
class ArchiveExpander(
    private val workDir: File,
    private val onProgress: (String) -> Unit = {},
) {
    private val treeDir = File(workDir, "tree").apply { mkdirs() }
    private var stageCount = 0

    /** caminho virtual -> arquivo extraído */
    val files = LinkedHashMap<String, File>()
    val errors = mutableListOf<Pair<String, String>>()
    val warnings = mutableListOf<String>()

    private val splitRegex = Regex("^(.*\\.zip)(?:\\.t\\d+)?\\.(\\d{2,4})$", RegexOption.IGNORE_CASE)
    private val partRegex = Regex("^(.*\\.zip)\\.part(\\d+)$", RegexOption.IGNORE_CASE)
    private val markers = setOf("character.json", "animacoes_instrucoes.json", "combate_e_habilidades.json")

    fun expand(sources: List<ImportSource>) = expand(sources, depth = 0)

    private fun expand(sources: List<ImportSource>, depth: Int) {
        val splitGroups = LinkedHashMap<String, MutableList<Pair<Int, ImportSource>>>()
        val zips = mutableListOf<ImportSource>()
        val loose = mutableListOf<ImportSource>()

        for (source in sources) {
            val match = splitRegex.find(source.path) ?: partRegex.find(source.path)
            when {
                match != null -> splitGroups
                    .getOrPut(match.groupValues[1]) { mutableListOf() }
                    .add((match.groupValues[2].toIntOrNull() ?: 1) to source)
                source.path.endsWith(".zip", ignoreCase = true) -> zips.add(source)
                else -> loose.add(source)
            }
        }

        // Arquivos soltos primeiro: assim um ZIP com o mesmo conteúdo não os sobrescreve.
        for (source in loose) {
            val path = normalize(source.path)
            val out = safeFile(treeDir, path) ?: continue
            try {
                source.open()?.use { input ->
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { input.copyTo(it) }
                    files[path] = out
                }
            } catch (e: Exception) {
                errors.add(path to "Erro ao ler \"$path\": ${e.message}")
            }
        }

        zips.forEachIndexed { index, source ->
            onProgress("Abrindo arquivo ${index + 1}/${zips.size}: ${source.path.substringAfterLast('/')}...")
            unpack(source.path, depth) { source.open() }
        }

        for ((base, parts) in splitGroups) {
            parts.sortBy { it.first }
            val missing = parts.indices.firstOrNull { parts[it].first != it + 1 }
            if (missing != null) {
                warnings.add("Arquivo dividido \"$base\" pode estar faltando partes (esperado parte ${missing + 1}, encontrado ${parts[missing].first}).")
            }
            onProgress("Unindo partes de ${base.substringAfterLast('/')} (${parts.size} parte(s))...")
            unpack(base, depth) {
                val streams = parts.mapNotNull { it.second.open() }
                if (streams.isEmpty()) null else SequenceInputStream(Collections.enumeration(streams))
            }
        }
    }

    private fun unpack(archivePath: String, depth: Int, open: () -> InputStream?) {
        val stage = File(workDir, "zip_${stageCount++}").apply { mkdirs() }
        val entries = LinkedHashMap<String, File>()
        try {
            val stream = open() ?: throw IllegalStateException("não foi possível abrir o arquivo")
            ZipInputStream(stream.buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val path = normalize(entry.name)
                    if (!entry.isDirectory && path.isNotEmpty() && !path.startsWith("__MACOSX/") &&
                        !path.endsWith(".gif", ignoreCase = true)
                    ) {
                        val out = safeFile(stage, path)
                        if (out != null) {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { zis.copyTo(it) }
                            entries[path] = out
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            if (entries.isEmpty()) throw IllegalStateException("ZIP vazio, corrompido ou incompleto")
        } catch (e: Exception) {
            errors.add(archivePath to "Erro ao abrir \"${archivePath.substringAfterLast('/')}\": ${e.message}")
            stage.deleteRecursively()
            return
        }

        // Partes de um mesmo export precisam se juntar na mesma árvore. Só isolamos o ZIP quando
        // ele traria um segundo manifesto para o mesmo lugar (outro ninja sem subpasta).
        val folder = normalize(archivePath).substringBeforeLast('/', "")
        var prefix = if (folder.isEmpty()) "" else "$folder/"
        val collides = entries.any { (path, file) ->
            path.substringAfterLast('/') in markers &&
                files["$prefix$path"]?.let { !it.readBytes().contentEquals(file.readBytes()) } == true
        }
        if (collides) {
            val name = archivePath.substringAfterLast('/').substringBeforeLast('.')
            prefix += "${name}_$stageCount/"
        }

        val nested = mutableListOf<ImportSource>()
        for ((path, file) in entries) {
            val virtual = "$prefix$path"
            val isArchive = path.endsWith(".zip", ignoreCase = true) ||
                splitRegex.matches(path) || partRegex.matches(path)
            if (isArchive && depth < MAX_NESTING) {
                nested.add(ImportSource(virtual) { file.inputStream() })
            } else {
                files[virtual] = file
            }
        }
        if (nested.isNotEmpty()) expand(nested, depth + 1)
    }

    private fun normalize(raw: String): String =
        raw.replace('\\', '/').replace(Regex("/+"), "/").trimStart('/')

    /** Protege contra "zip slip" (caminhos que escapam da pasta de destino). */
    private fun safeFile(root: File, path: String): File? {
        if (path.isEmpty()) return null
        val file = File(root, path)
        return file.takeIf { it.canonicalPath.startsWith(root.canonicalPath + File.separator) }
    }

    private companion object {
        const val MAX_NESTING = 2
    }
}
