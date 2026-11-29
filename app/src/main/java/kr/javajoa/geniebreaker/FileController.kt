package kr.javajoa.geniebreaker

import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract as Docs
import android.provider.Settings
import android.text.format.Formatter
import androidx.documentfile.provider.DocumentFile
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/** Local explorer. Only app folders and explicitly granted document trees are reachable. */
internal class FileController(private val activity: Activity, private val changed: () -> Unit) {
    private val worker = Executors.newSingleThreadExecutor()
    private val known = mutableMapOf<String, DocumentFile>()
    private val roots = mutableSetOf<String>()
    private val writable = mutableSetOf<String>()
    private var clipboard: String? = null
    private var cut = false
    private val resolver get() = activity.contentResolver
    // Do not offer cloud-backed document trees: this explorer must never upload local data.
    companion object {
        private val explorerRequests = setOf("files.list", "files.action", "open", "storage.list", "clean")
        fun isLocalDocument(uri: Uri) = uri.scheme == "content" && uri.authority in setOf(
            "com.android.externalstorage.documents", "com.android.providers.downloads.documents", "com.android.providers.media.documents")
    }
    fun handle(call: MethodCall, result: MethodChannel.Result): Boolean {
        if (call.method == "pick") {
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(Intent.EXTRA_LOCAL_ONLY, true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 620)
            result.success(null); return true
        }
        if (call.method !in explorerRequests) return false
        worker.execute {
            try {
                val answer = executeRequest(call)
                activity.runOnUiThread { if (!activity.isDestroyed) result.success(answer) }
            } catch (error: Exception) {
                val code = Diagnostics.record(activity, "File request", error)
                activity.runOnUiThread { if (!activity.isDestroyed) result.error("files", "${error.message ?: "파일 요청 실패"} [$code]", null) }
            }
        }
        return true
    }
    private fun executeRequest(call: MethodCall): Any? = when (call.method) {
        "files.list" -> FileWork.reading { listing(call.arguments as? String ?: "") }
        "files.action" -> mutate(call.arguments as Map<*, *>)
        "storage.list" -> StorageTools.snapshot(activity)
        "clean" -> StorageTools.clean(activity, call.arguments as String)
        "open" -> {
            open(call.arguments as String)
            null
        }
        else -> error("Unsupported file request")
    }

    private fun rootFile(kind: String): File = when (kind) {
        "local" -> File(activity.filesDir, "browser").apply { mkdirs() }
        "apks" -> File(activity.filesDir, "edited").apply { mkdirs() }
        "cache" -> activity.cacheDir
        else -> error("허용되지 않은 위치")
    }
    internal fun local(path: String): File {
        val parts = path.split(':', limit = 2)
        val root = rootFile(parts[0]).canonicalFile
        val file = File(root, parts.getOrElse(1) { "" }).canonicalFile
        require(file == root || file.path.startsWith(root.path + File.separator)) { "허용된 폴더 밖에는 접근할 수 없습니다" }
        return file
    }
    private fun key(doc: DocumentFile): String = key(doc.uri)
    private fun key(uri: Uri): String = if (uri.scheme == "file") "file:${File(requireNotNull(uri.path)).canonicalPath}" else "${uri.authority}:${Docs.getDocumentId(uri)}"
    private fun document(path: String): DocumentFile {
        val doc = if (path.startsWith("content:")) known[path] ?: error("저장소 연결에서 폴더를 다시 선택하세요") else DocumentFile.fromFile(local(path))
        require(doc.exists()) { "파일이 없습니다. 새로고침하세요." }
        return doc
    }
    private fun remember(doc: DocumentFile, parentPath: String, write: Boolean): String {
        val path = if (doc.uri.scheme == "file") {
            val root = rootFile(parentPath.substringBefore(':')).canonicalFile
            val relative = File(requireNotNull(doc.uri.path)).canonicalFile.relativeTo(root).invariantSeparatorsPath
            parentPath.substringBefore(':') + ":" + relative
        } else doc.uri.toString()
        known[path] = doc
        if (write) writable.add(path) else writable.remove(path)
        return path
    }
    private data class EntryMetadata(
        val name: String?,
        val directory: Boolean,
        val bytes: Long,
        val modified: Long,
        val writable: Boolean
    )

    private fun entry(doc: DocumentFile, path: String, metadata: EntryMetadata? = null): Map<String, Any> {
        val info = metadata ?: EntryMetadata(
            doc.name, doc.isDirectory, doc.length(), doc.lastModified(),
            path in writable && doc.canWrite()
        )
        return mapOf(
            "name" to (info.name ?: "폴더"),
            "path" to path,
            "directory" to info.directory,
            "bytes" to info.bytes,
            "modified" to info.modified,
            "writable" to (path in writable && info.writable),
            "root" to (path in roots),
            "detail" to if (info.directory) "폴더" else Formatter.formatFileSize(activity, info.bytes)
        )
    }

    private fun treeMetadata(folder: DocumentFile): Map<String, EntryMetadata> {
        val uri = folder.uri
        if (uri.scheme != "content" || !Docs.isTreeUri(uri)) return emptyMap()
        val projection = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS
        )
        val children = Docs.buildChildDocumentsUriUsingTree(uri, Docs.getDocumentId(uri))
        return try {
            resolver.query(children, projection, null, null, null)?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                val nameColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
                val typeColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
                val sizeColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_SIZE)
                val modifiedColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_LAST_MODIFIED)
                val flagsColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_FLAGS)
                buildMap {
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(idColumn) ?: continue
                        val directory = cursor.getString(typeColumn) == Document.MIME_TYPE_DIR
                        val flags = cursor.getInt(flagsColumn)
                        val supportMask = Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE or
                            (if (directory) Document.FLAG_DIR_SUPPORTS_CREATE else 0)
                        val child = Docs.buildDocumentUriUsingTree(uri, id)
                        val canWrite = flags and supportMask != 0 &&
                            activity.checkCallingOrSelfUriPermission(child, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
                            PackageManager.PERMISSION_GRANTED
                        put(child.toString(), EntryMetadata(
                            cursor.getString(nameColumn), directory, cursor.getLong(sizeColumn),
                            cursor.getLong(modifiedColumn), canWrite
                        ))
                    }
                }
            }.orEmpty()
        } catch (_: Exception) {
            // Older providers may support DocumentFile listing without accepting a wide projection.
            emptyMap()
        }
    }

    internal fun listing(path: String): Map<String, Any> {
        val entries: List<Map<String, Any>>
        val title: String
        if (path.isEmpty()) {
            roots.clear()
            val items = mutableListOf<Map<String, Any>>()
            for ((kind, label) in listOf("local" to "내 파일", "apks" to "듀얼앱 설치 파일", "cache" to "앱 캐시")) {
                val handle = "$kind:"
                roots.add(handle)
                val doc = DocumentFile.fromFile(rootFile(kind)); known[handle] = doc
                if (kind == "local") writable.add(handle)
                items += entry(doc, handle) + mapOf("name" to label)
            }
            resolver.persistedUriPermissions.filter { it.isReadPermission && isLocalDocument(it.uri) }.forEach { permission ->
                DocumentFile.fromTreeUri(activity, permission.uri)?.let { doc ->
                    val handle = doc.uri.toString(); known[handle] = doc; roots.add(handle)
                    if (permission.isWritePermission) writable.add(handle) else writable.remove(handle)
                    items += entry(doc, handle)
                }
            }
            entries = items; title = "파일 탐색기"
        } else {
            val doc = document(path); require(doc.isDirectory) { "폴더가 아닙니다" }
            title = doc.name ?: "폴더"
            val children = doc.listFiles()
            val metadata = if (children.size > 1) treeMetadata(doc) else emptyMap()
            entries = children.map { child ->
                val childPath = remember(child, path, path in writable)
                // Canonical validation also rejects symlinks outside an app root.
                if (!childPath.startsWith("content:")) local(childPath)
                entry(child, childPath, metadata[childPath])
            }.sortedWith(compareByDescending<Map<String, Any>> { it["directory"] == true }.thenBy { it["name"].toString().lowercase() })
        }
        return mapOf("title" to title, "path" to path, "entries" to entries,
            "writable" to (path in writable), "clipboard" to (clipboard?.let { known[it]?.name } ?: ""), "cut" to cut)
    }
    private fun validName(name: String): String {
        require(name.isNotBlank() && name !in setOf(".", "..") && name.length <= 120 && name.none { it == '/' || it == '\\' || it.code < 32 }) { "이름을 확인한 뒤 다시 입력하세요" }
        return name
    }
    private fun requireWrite(path: String, allowRoot: Boolean = false): DocumentFile {
        require(path in writable && (allowRoot || path !in roots)) { "이 위치는 읽기 전용입니다. 쓰기 권한으로 폴더를 연결하세요." }
        return document(path).also { require(it.canWrite()) { "쓰기 권한이 없습니다" } }
    }
    private data class TransferItem(val uri: Uri, val name: String, val mime: String) {
        val directory get() = mime == Document.MIME_TYPE_DIR
    }
    private data class Snapshot(val item: TransferItem, val children: List<Snapshot>)

    private fun localTransferItem(file: File): TransferItem {
        require(file.canonicalFile == file.absoluteFile) { "심볼릭 링크는 복사할 수 없습니다" }
        val mime = when {
            file.isDirectory -> Document.MIME_TYPE_DIR
            file.isFile -> DocumentFile.fromFile(file).type ?: "application/octet-stream"
            else -> throw IOException("파일 종류를 확인할 수 없습니다")
        }
        return TransferItem(Uri.fromFile(file), validName(file.name), mime)
    }

    private fun queryTransferItems(tree: Uri, uri: Uri, limit: Int): List<TransferItem> =
        readTransferRows(resolver.query(uri, transferProjection, null, null, null), limit).map {
            TransferItem(Docs.buildDocumentUriUsingTree(tree, it.id), validName(it.name), it.mime)
        }

    private fun capture(doc: DocumentFile): Snapshot {
        val uri = doc.uri
        val item = if (uri.scheme == "file") {
            localTransferItem(File(requireNotNull(uri.path)))
        } else {
            require(isLocalDocument(uri) && Docs.isTreeUri(uri)) { "연결된 로컬 폴더만 복사할 수 있습니다" }
            queryTransferItems(uri, uri, 1).singleOrNull()?.takeIf { it.uri == uri }
                ?: throw IOException("원본 파일을 확인할 수 없습니다")
        }
        return capture(item, mutableSetOf())
    }

    private fun capture(item: TransferItem, visited: MutableSet<Uri>, depth: Int = 0): Snapshot {
        require(depth <= 64 && visited.size < 10000 && visited.add(item.uri)) { "폴더 구조가 너무 깊거나 항목 수가 한도를 넘었거나 순환 참조가 있습니다" }
        val children = if (!item.directory) emptyList() else if (item.uri.scheme == "file") {
            val files = File(requireNotNull(item.uri.path)).listFiles()
                ?: throw IOException("폴더 목록을 끝까지 읽지 못했습니다")
            require(files.size <= 10000 - visited.size) { "폴더 항목 수가 한도를 넘었습니다" }
            files.map(::localTransferItem)
        } else {
            val childrenUri = Docs.buildChildDocumentsUriUsingTree(item.uri, Docs.getDocumentId(item.uri))
            queryTransferItems(item.uri, childrenUri, 10000 - visited.size)
        }
        return Snapshot(item, children.sortedBy { it.uri.toString() }.map { capture(it, visited, depth + 1) })
    }

    private fun copy(snapshot: Snapshot, target: DocumentFile): DocumentFile {
        val source = snapshot.item
        val name = source.name
        require(target.findFile(name) == null) { "같은 이름의 항목이 있습니다. 이름을 바꾸거나 다른 폴더를 선택하세요." }
        val created = if (source.directory) target.createDirectory(name)
            else if (target.uri.scheme == "file") {
                // FileDocumentFile.createFile appends the MIME extension even when already present.
                // Preserve the exact filename and atomically refuse existing files.
                val file = File(requireNotNull(target.uri.path), name)
                require(file.createNewFile()) { "같은 이름의 항목이 있습니다" }
                DocumentFile.fromFile(file)
            } else target.createFile(source.mime, name)
        requireNotNull(created) { "파일을 생성하지 못했습니다" }
        try {
            if (source.directory) snapshot.children.forEach { copy(it, created) }
            else resolver.openInputStream(source.uri)?.use { input ->
                resolver.openOutputStream(created.uri, "wt")?.use { output -> input.copyTo(output) } ?: error("파일을 쓸 수 없습니다")
            } ?: error("파일을 읽지 못했습니다")
            return created
        } catch (error: Exception) {
            val removed = created.delete()
            if (!removed) throw java.io.IOException("복사에 실패했습니다. 대상에 남은 파일을 확인하세요.", error)
            throw error
        }
    }
    internal fun mutate(args: Map<*, *>): Map<String, Any> {
        check(FileWork.lock.writeLock().tryLock()) { "파일 작업 중입니다. 잠시 후 다시 시도하세요." }
        try {
            check(FileWork.pending.get() == 0) { "설치 파일 준비 중. 잠시 후 다시 시도하세요." }
            val action = args["action"] as String
            val path = args["path"] as? String ?: ""
            var selected = ""
            when (action) {
                "clearClipboard" -> {
                    clipboard = null
                    cut = false
                }
                "copy", "cut" -> {
                    require(path !in roots) { "저장소의 최상위 폴더는 선택할 수 없습니다" }
                    if (action == "cut") requireWrite(path) else document(path)
                    clipboard = path; cut = action == "cut"
                }
                "mkdir" -> {
                    val parent = requireWrite(path, true); val name = validName(args["name"] as String)
                    require(parent.findFile(name) == null) { "같은 이름의 항목이 있습니다" }
                    selected = remember(requireNotNull(parent.createDirectory(name)) { "폴더를 생성하지 못했습니다" }, path, true)
                }
                "rename" -> {
                    val doc = requireWrite(path); val name = validName(args["name"] as String)
                    val parent = args["parent"] as String
                    val parentDoc = document(parent)
                    require(parentDoc.listFiles().any { key(it) == key(doc) }) { "상위 폴더를 다시 여세요" }
                    require(parentDoc.findFile(name) == null) { "같은 이름의 항목이 있습니다" }
                    require(doc.renameTo(name)) { "이름을 변경하지 못했습니다" }
                    known.remove(path); writable.remove(path)
                    selected = remember(doc, parent, true)
                    if (clipboard == path) clipboard = selected
                }
                "delete" -> {
                    require(requireWrite(path).delete()) { "일부 파일을 삭제하지 못했습니다. 목록을 새로고침해 남은 파일을 확인하세요." }
                    known.remove(path); writable.remove(path); if (clipboard == path) clipboard = null
                }
                "paste" -> {
                    val sourcePath = clipboard ?: error("복사하거나 이동할 파일을 선택하세요")
                    val source = if (cut) requireWrite(sourcePath) else document(sourcePath)
                    val target = requireWrite(path, true); require(target.isDirectory)
                    val snapshot = capture(source)
                    val targetKey = key(target)
                    fun Snapshot.containsTarget(): Boolean =
                        key(item.uri) == targetKey || children.any { it.containsTarget() }
                    require(!snapshot.containsTarget()) { "선택한 폴더를 같은 위치나 하위 폴더로 복사하거나 이동할 수 없습니다" }
                    val created = copy(snapshot, target)
                    selected = remember(created, path, true)
                    if (cut) {
                        // Check again before the destructive step. A changed or unreadable
                        // tree leaves both the original and the completed destination copy.
                        if (snapshot.item.directory) {
                            val message = "원본 폴더가 변경되었거나 목록을 확인할 수 없습니다. 원본은 삭제하지 않았습니다."
                            val afterCopy = try { capture(source) }
                                catch (failure: Exception) { throw IOException(message, failure) }
                            if (afterCopy != snapshot) throw IOException(message)
                        }
                        require(source.delete()) { "대상 폴더에 복사했습니다. 원본 삭제에 실패했으므로 두 위치의 파일을 확인하세요." }
                        known.remove(sourcePath); writable.remove(sourcePath); clipboard = null
                    }
                }
                else -> error("지원하지 않는 작업")
            }
            return mapOf("selected" to selected)
        } finally { FileWork.lock.writeLock().unlock() }
    }
    private fun importApk(uri: Uri): File {
        val directory = File(activity.cacheDir, "imports").apply { mkdirs() }
        val file = File.createTempFile("import-", ".apk", directory)
        try {
            val stream = resolver.openInputStream(uri) ?: error("파일을 읽지 못했습니다")
            stream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 200L * 1024 * 1024) { "200MB 이하 APK만 설치할 수 있습니다" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    private fun open(path: String) = FileWork.reading {
        val doc = document(path)
        require(doc.isFile) { "열 수 있는 파일을 선택하세요." }
        val localFile = if (doc.uri.scheme == "file") local(path) else null
        val apkType = "application/vnd.android.package-archive"
        val type = localFile?.let(BrowseFiles::type) ?: resolver.getType(doc.uri) ?: "application/octet-stream"
        if (type == apkType || doc.name?.endsWith(".apk", ignoreCase = true) == true) {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                activity.runOnUiThread {
                    if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                    val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", activity.packageName, null))
                    val opened = openScreen(activity, settings)
                    TvMenus.notice(activity, if (opened) "설치 권한을 허용한 뒤 APK를 다시 선택하세요."
                        else "TV 설정에서 GenieBreaker의 ‘알 수 없는 앱 설치’를 허용한 뒤 APK를 다시 선택하세요.")
                }
                return@reading
            }
            val file = localFile ?: importApk(doc.uri)
            var submitted = false
            try {
                val pkg = activity.packageManager.getPackageArchiveInfo(file.path, 0)
                    ?: error("Android에서 APK 정보를 읽을 수 없습니다")
                SessionInstaller.submit(activity, file, pkg.packageName, deleteAfterStaging = localFile == null)
                submitted = true
            } finally {
                if (localFile == null && !submitted) file.delete()
            }
        } else {
            val uri = if (localFile == null) doc.uri else BrowseFiles.grant(activity, localFile)
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("파일", uri) }
                if (!openScreen(activity, intent)) TvMenus.notice(activity, "이 파일 형식을 열 수 있는 앱을 찾지 못했습니다.")
            }
        }
    }
    fun result(request: Int, result: Int, data: Intent?): Boolean {
        if (request != 620) return false
        if (result == Activity.RESULT_OK) data?.data?.let { uri ->
            try {
                require(isLocalDocument(uri)) { "내부 저장소 또는 USB의 폴더를 선택하세요" }
                val flags = requireNotNull(data).flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                require(flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) { "폴더 읽기 권한이 필요합니다" }
                if (flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0) {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } else resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                changed()
            } catch (error: Exception) { TvMenus.notice(activity, "폴더 권한을 저장하지 못했습니다. [${Diagnostics.record(activity, "Folder permission", error)}]") }
        }
        return true
    }
    fun close() { worker.shutdown() }
}

// Unlike DocumentFile.listFiles(), this reader never treats a failed or still
// loading provider query as a completed listing, even after receiving rows.
private val transferProjection = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
internal data class TransferRow(val id: String, val name: String, val mime: String)

internal fun readTransferRows(cursor: Cursor?, limit: Int): List<TransferRow> =
    (cursor ?: throw IOException("폴더 목록을 끝까지 읽지 못했습니다")).use {
        fun requireComplete() {
            val extras = it.extras
            if (extras.getBoolean(Docs.EXTRA_LOADING) || extras.containsKey(Docs.EXTRA_ERROR)) {
                throw IOException("폴더 목록을 끝까지 읽지 못했습니다")
            }
        }
        requireComplete()
        val id = it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
        val name = it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
        val mime = it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
        fun value(column: Int): String =
            it.getString(column)?.takeIf(String::isNotBlank) ?: throw IOException("파일 정보를 확인할 수 없습니다")
        val expected = it.count
        require(expected in 0..limit) { "폴더 항목 수가 한도를 넘었습니다" }
        val rows = buildList {
            while (it.moveToNext()) {
                check(size < expected) { "폴더 목록이 변경되었습니다" }
                add(TransferRow(value(id), value(name), value(mime)))
            }
        }
        requireComplete()
        if (rows.size != expected) throw IOException("폴더 목록을 끝까지 읽지 못했습니다")
        rows
    }
