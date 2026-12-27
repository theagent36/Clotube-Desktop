package com.clotube.desktop.media

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.PointerByReference
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object MpvConst {
    // mpv_format
    const val MPV_FORMAT_NONE = 0
    const val MPV_FORMAT_STRING = 1
    const val MPV_FORMAT_OSD_STRING = 2
    const val MPV_FORMAT_FLAG = 3
    const val MPV_FORMAT_INT64 = 4
    const val MPV_FORMAT_DOUBLE = 5
    const val MPV_FORMAT_NODE = 6
    const val MPV_FORMAT_NODE_ARRAY = 7
    const val MPV_FORMAT_NODE_MAP = 8

    // mpv_event_id
    const val MPV_EVENT_NONE = 0
    const val MPV_EVENT_SHUTDOWN = 1
    const val MPV_EVENT_START_FILE = 6
    const val MPV_EVENT_END_FILE = 7
    const val MPV_EVENT_FILE_LOADED = 8
    const val MPV_EVENT_SEEK = 20
    const val MPV_EVENT_PLAYBACK_RESTART = 21
    const val MPV_EVENT_PROPERTY_CHANGE = 22

    // mpv_end_file_reason
    const val MPV_END_FILE_REASON_EOF = 0
    const val MPV_END_FILE_REASON_ERROR = 4

    // mpv_render_param_type & software/opengl render constants
    const val MPV_RENDER_API_TYPE_SW = "sw"
    const val MPV_RENDER_API_TYPE_OPENGL = "opengl"
    const val MPV_RENDER_PARAM_INVALID = 0
    const val MPV_RENDER_PARAM_API_TYPE = 1
    const val MPV_RENDER_PARAM_OPENGL_INIT_PARAMS = 2
    const val MPV_RENDER_PARAM_OPENGL_FBO = 3
    const val MPV_RENDER_PARAM_FLIP_Y = 4
    const val MPV_RENDER_PARAM_SW_SIZE = 17
    const val MPV_RENDER_PARAM_SW_FORMAT = 18
    const val MPV_RENDER_PARAM_SW_STRIDE = 19
    const val MPV_RENDER_PARAM_SW_POINTER = 20
    const val MPV_RENDER_UPDATE_FRAME = 1L
}

@Structure.FieldOrder("event_id", "error", "reply_userdata", "data")
open class MpvEvent() : Structure() {
    @JvmField var event_id: Int = 0
    @JvmField var error: Int = 0
    @JvmField var reply_userdata: Long = 0L
    @JvmField var data: Pointer? = null

    constructor(pointer: Pointer) : this() {
        useMemory(pointer)
        read()
    }
}

@Structure.FieldOrder("name", "format", "data")
open class MpvEventProperty() : Structure() {
    @JvmField var name: Pointer? = null
    @JvmField var format: Int = 0
    @JvmField var data: Pointer? = null

    constructor(pointer: Pointer) : this() {
        useMemory(pointer)
        read()
    }
}

@Structure.FieldOrder(
    "reason",
    "error",
    "playlist_entry_id",
    "playlist_insert_id",
    "playlist_insert_num_entries"
)
open class MpvEventEndFile() : Structure() {
    @JvmField var reason: Int = 0
    @JvmField var error: Int = 0
    @JvmField var playlist_entry_id: Long = 0L
    @JvmField var playlist_insert_id: Long = 0L
    @JvmField var playlist_insert_num_entries: Int = 0

    constructor(pointer: Pointer) : this() {
        useMemory(pointer)
        read()
    }
}

@Structure.FieldOrder("type", "data")
open class MpvRenderParam() : Structure() {
    @JvmField var type: Int = 0
    @JvmField var data: Pointer? = null

    companion object {
        private val loggedStructSizeCheck = AtomicBoolean(false)

        fun nativeSize(): Int = MpvRenderParam().size()

        @Suppress("UNCHECKED_CAST")
        fun createArray(entries: List<Pair<Int, Pointer?>>): Array<MpvRenderParam> {
            val base = MpvRenderParam()
            if (loggedStructSizeCheck.compareAndSet(false, true)) {
                val actualSize = base.size()
                if (actualSize != 16) {
                    System.err.println(
                        "[LibMpvNative] Unexpected MpvRenderParam struct size: $actualSize bytes (expected 16), fieldOrder=${base.fieldOrder}"
                    )
                } else {
                    println("[LibMpvNative] Verified MpvRenderParam struct size = 16 bytes (Win64 ABI OK)")
                }
            }
            val array = base.toArray(entries.size + 1) as Array<MpvRenderParam>
            entries.forEachIndexed { index, (paramType, paramData) ->
                val elem = array[index]
                elem.type = paramType
                elem.data = paramData
                elem.write()
            }
            val terminator = array[entries.size]
            terminator.type = MpvConst.MPV_RENDER_PARAM_INVALID
            terminator.data = null
            terminator.write()
            return array
        }
    }
}

interface MpvRenderUpdateFn : Callback {
    fun invoke(cbCtx: Pointer?)
}

fun interface MpvOpenGlGetProcAddressFn : Callback {
    fun invoke(ctx: Pointer?, name: String?): Pointer?
}

@Structure.FieldOrder("get_proc_address", "get_proc_address_ctx")
open class MpvOpenGlInitParams() : Structure() {
    @JvmField var get_proc_address: MpvOpenGlGetProcAddressFn? = null
    @JvmField var get_proc_address_ctx: Pointer? = null

    companion object {
        fun nativeSize(): Int = MpvOpenGlInitParams().size()
    }
}

@Structure.FieldOrder("fbo", "w", "h", "internal_format")
open class MpvOpenGlFbo() : Structure() {
    @JvmField var fbo: Int = 0
    @JvmField var w: Int = 0
    @JvmField var h: Int = 0
    @JvmField var internal_format: Int = 0

    companion object {
        fun nativeSize(): Int = MpvOpenGlFbo().size()
    }
}

interface LibMpvLibrary : Library {
    fun mpv_client_api_version(): Long
    fun mpv_error_string(error: Int): String?
    fun mpv_free(data: Pointer?)

    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_wakeup(ctx: Pointer)

    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_set_property(ctx: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_get_property(ctx: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int

    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_command_async(ctx: Pointer, replyUserdata: Long, args: Array<String?>): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): MpvEvent?

    fun mpv_render_context_create(res: PointerByReference, mpv: Pointer, params: MpvRenderParam): Int
    fun mpv_render_context_set_update_callback(
        ctx: Pointer,
        callback: MpvRenderUpdateFn?,
        callbackCtx: Pointer?
    )
    fun mpv_render_context_update(ctx: Pointer): Long
    fun mpv_render_context_render(ctx: Pointer, params: MpvRenderParam): Int
    fun mpv_render_context_free(ctx: Pointer)
}

object LibMpvLoader {
    private const val DLL_FILE_NAME = "libmpv-2.dll"
    private const val LIB_SEARCH_NAME = "libmpv-2"

    private val loadLock = Any()

    @Volatile
    private var attemptedLoad = false

    @Volatile
    private var cachedLibrary: LibMpvLibrary? = null

    @Volatile
    private var resolvedDir: File? = null

    fun findBundledDirectory(): File? {
        val resourcesDir = System.getProperty("compose.application.resources.dir")
        val candidateDirs = listOfNotNull(
            resourcesDir?.let { File(it, "windows/mpv") },
            resourcesDir?.let { File(it, "mpv") },
            File("package-resources/windows/mpv"),
            File("mpv")
        )
        return candidateDirs.firstOrNull { dir ->
            dir.exists() && File(dir, DLL_FILE_NAME).isFile
        }
    }

    fun isAvailable(): Boolean {
        return try {
            findBundledDirectory() != null
        } catch (_: Throwable) {
            false
        }
    }

    fun getResolvedDirectory(): File? = resolvedDir ?: findBundledDirectory()

    fun loadOrNull(): LibMpvLibrary? {
        if (attemptedLoad) return cachedLibrary
        synchronized(loadLock) {
            if (attemptedLoad) return cachedLibrary
            attemptedLoad = true

            val mpvDir = findBundledDirectory()
            if (mpvDir == null) {
                println("[LibMpvLoader] Bundled $DLL_FILE_NAME not found in resources/mpv paths.")
                return null
            }

            val dllFile = File(mpvDir, DLL_FILE_NAME)
            val dirPath = mpvDir.absolutePath
            return try {
                NativeLibrary.addSearchPath(LIB_SEARCH_NAME, dirPath)
                val options = mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")
                val lib = Native.load(dllFile.absolutePath, LibMpvLibrary::class.java, options)
                val apiVersion = lib.mpv_client_api_version()
                val major = (apiVersion ushr 16) and 0xFFFFL
                val minor = apiVersion and 0xFFFFL
                resolvedDir = mpvDir
                cachedLibrary = lib
                println("[LibMpvLoader] Loaded ${dllFile.absolutePath} (client API v$major.$minor / raw=$apiVersion)")
                lib
            } catch (t: Throwable) {
                System.err.println("[LibMpvLoader] Failed to load ${dllFile.absolutePath}: ${t.javaClass.simpleName}: ${t.message}")
                null
            }
        }
    }

    fun getStringAndFree(lib: LibMpvLibrary, ctx: Pointer, property: String): String? {
        val ptr = lib.mpv_get_property_string(ctx, property) ?: return null
        return try {
            ptr.getString(0L, "UTF-8")
        } finally {
            try {
                lib.mpv_free(ptr)
            } catch (_: Throwable) {}
        }
    }
}
