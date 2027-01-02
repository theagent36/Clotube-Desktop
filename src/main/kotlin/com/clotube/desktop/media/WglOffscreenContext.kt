package com.clotube.desktop.media

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HDC
import com.sun.jna.platform.win32.WinDef.HMODULE
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.win32.StdCallLibrary
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Self-contained, thread-confined off-screen Win32 WGL OpenGL context with FBO target and
 * optional double-buffered PBO BGRA readback for libmpv GPU rendering.
 *
 * Threading invariant: ALL OpenGL and WGL calls — including [ensureTarget], [readBgraInto],
 * [makeCurrent], and [close] — MUST execute on the owning render thread.
 */
class WglOffscreenContext private constructor(
    private val hwnd: HWND,
    private val hdc: HDC,
    private var hglrc: Pointer,
    private val glApi: GlBindings,
    val rendererName: String,
    val glVersion: String,
    val isUsingPbo: Boolean
) : Closeable {

    private interface Gdi32Wgl : StdCallLibrary {
        fun ChoosePixelFormat(hdc: HDC, pfd: Pointer): Int
        fun SetPixelFormat(hdc: HDC, format: Int, pfd: Pointer): Boolean
    }

    private interface OpenGl32 : StdCallLibrary {
        fun wglCreateContext(hdc: HDC): Pointer?
        fun wglMakeCurrent(hdc: HDC?, hglrc: Pointer?): Boolean
        fun wglDeleteContext(hglrc: Pointer): Boolean
        fun wglGetProcAddress(name: String): Pointer?
        fun glGenTextures(n: Int, textures: Pointer)
        fun glBindTexture(target: Int, texture: Int)
        fun glTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            format: Int,
            type: Int,
            pixels: Pointer?
        )
        fun glTexParameteri(target: Int, pname: Int, param: Int)
        fun glDeleteTextures(n: Int, textures: Pointer)
        fun glReadPixels(
            x: Int,
            y: Int,
            width: Int,
            height: Int,
            format: Int,
            type: Int,
            pixels: Pointer?
        )
        fun glPixelStorei(pname: Int, param: Int)
        fun glViewport(x: Int, y: Int, width: Int, height: Int)
        fun glFinish()
        fun glFlush()
        fun glGetString(name: Int): Pointer?
        fun glGetError(): Int
    }

    private interface Kernel32Ext : StdCallLibrary {
        fun GetProcAddress(hModule: HMODULE, lpProcName: String): Pointer?
    }

    private class GlBindings(
        val opengl32: OpenGl32,
        val glGenFramebuffers: Function,
        val glBindFramebuffer: Function,
        val glFramebufferTexture2D: Function,
        val glCheckFramebufferStatus: Function,
        val glDeleteFramebuffers: Function,
        val glGenBuffers: Function?,
        val glBindBuffer: Function?,
        val glBufferData: Function?,
        val glMapBuffer: Function?,
        val glUnmapBuffer: Function?,
        val glDeleteBuffers: Function?,
        val mpvGetProcAddressFn: MpvOpenGlGetProcAddressFn
    ) {
        val pboAvailable: Boolean = glGenBuffers != null &&
            glBindBuffer != null &&
            glBufferData != null &&
            glMapBuffer != null &&
            glUnmapBuffer != null &&
            glDeleteBuffers != null
    }

    private val closed = AtomicBoolean(false)
    private var fboId: Int = 0
    private var textureId: Int = 0
    private var pboIds = IntArray(2)
    private var targetWidth: Int = 0
    private var targetHeight: Int = 0
    private var pboIndex: Int = 0
    private var pboPrimed: Boolean = false
    private var readFallbackMem: Memory? = null
    private val bindFboArgs = arrayOf<Any>(GL_FRAMEBUFFER, 0)
    private val bindPboArgs = arrayOf<Any>(GL_PIXEL_PACK_BUFFER, 0)
    private val mapPboReadArgs = arrayOf<Any>(GL_PIXEL_PACK_BUFFER, GL_READ_ONLY)
    private val unmapPboArgs = arrayOf<Any>(GL_PIXEL_PACK_BUFFER)

    val mpvGetProcAddressFn: MpvOpenGlGetProcAddressFn
        get() = glApi.mpvGetProcAddressFn

    val currentFboId: Int
        get() = fboId

    val currentWidth: Int
        get() = targetWidth

    val currentHeight: Int
        get() = targetHeight

    fun makeCurrent(): Boolean {
        if (closed.get()) return false
        return try {
            glApi.opengl32.wglMakeCurrent(hdc, hglrc)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Ensures the RGBA8 off-screen FBO (and double-buffered PBOs when supported) match [width] x [height].
     * Must be called on the owning render thread. Returns the OpenGL FBO ID.
     */
    fun ensureTarget(width: Int, height: Int): Int {
        check(!closed.get()) { "WglOffscreenContext is closed" }
        require(width > 0 && height > 0) { "Invalid FBO dimensions: ${width}x${height}" }
        if (fboId != 0 && textureId != 0 && targetWidth == width && targetHeight == height) {
            return fboId
        }

        deleteTargetResources()

        val idMem = Memory(4L)
        try {
            glApi.opengl32.glGenTextures(1, idMem)
            val newTex = idMem.getInt(0L)
            if (newTex == 0) {
                throw IllegalStateException("glGenTextures returned 0 (glError=0x${glApi.opengl32.glGetError().toString(16)})")
            }
            textureId = newTex

            glApi.opengl32.glBindTexture(GL_TEXTURE_2D, newTex)
            glApi.opengl32.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glApi.opengl32.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glApi.opengl32.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glApi.opengl32.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glApi.opengl32.glTexImage2D(
                GL_TEXTURE_2D,
                0,
                GL_RGBA8,
                width,
                height,
                0,
                GL_RGBA,
                GL_UNSIGNED_BYTE,
                null
            )
            glApi.opengl32.glBindTexture(GL_TEXTURE_2D, 0)

            idMem.setInt(0L, 0)
            glApi.glGenFramebuffers.invokeVoid(arrayOf<Any>(1, idMem))
            val newFbo = idMem.getInt(0L)
            if (newFbo == 0) {
                throw IllegalStateException("glGenFramebuffers returned 0")
            }
            fboId = newFbo

            glApi.glBindFramebuffer.invokeVoid(arrayOf<Any>(GL_FRAMEBUFFER, newFbo))
            glApi.glFramebufferTexture2D.invokeVoid(
                arrayOf<Any>(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, newTex, 0)
            )
            val status = glApi.glCheckFramebufferStatus.invokeInt(arrayOf<Any>(GL_FRAMEBUFFER))
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                throw IllegalStateException("FBO incomplete: status=0x${status.toString(16)}")
            }
            glApi.opengl32.glViewport(0, 0, width, height)

            val byteSize = width.toLong() * height.toLong() * 4L
            var pboActive = false
            if (isUsingPbo && glApi.pboAvailable) {
                Memory(8L).use { pboMem ->
                    pboMem.setInt(0L, 0)
                    pboMem.setInt(4L, 0)
                    glApi.glGenBuffers!!.invokeVoid(arrayOf<Any>(2, pboMem))
                    pboIds[0] = pboMem.getInt(0L)
                    pboIds[1] = pboMem.getInt(4L)
                }
                if (pboIds[0] != 0 && pboIds[1] != 0) {
                    for (id in pboIds) {
                        glApi.glBindBuffer!!.invokeVoid(arrayOf<Any>(GL_PIXEL_PACK_BUFFER, id))
                        glApi.glBufferData!!.invokeVoid(
                            arrayOf<Any?>(GL_PIXEL_PACK_BUFFER, byteSize, null, GL_STREAM_READ)
                        )
                    }
                    glApi.glBindBuffer!!.invokeVoid(arrayOf<Any>(GL_PIXEL_PACK_BUFFER, 0))
                    pboActive = true
                } else {
                    deletePbos()
                }
            }

            // Defer allocating the synchronous readback buffer when PBO DMA is active (~33 MB saved at 4K)
            readFallbackMem?.close()
            readFallbackMem = if (pboActive) null else Memory(byteSize)
            targetWidth = width
            targetHeight = height
            pboIndex = 0
            pboPrimed = false
            return newFbo
        } catch (t: Throwable) {
            deleteTargetResources()
            throw t
        } finally {
            try { idMem.close() } catch (_: Throwable) {}
        }
    }

    /**
     * Reads the active FBO as tightly packed BGRA8 bytes into [dst].
     * Uses ping-pong PBO DMA when available (with a synchronous read on frame 0 so Frame 1
     * displays immediately without a blank frame) and falls back cleanly to synchronous readback.
     * Must be called on the owning render thread.
     */
    fun readBgraInto(dst: ByteArray, width: Int, height: Int): Boolean {
        if (closed.get() || fboId == 0 || width <= 0 || height <= 0) return false
        val byteCountLong = width.toLong() * height.toLong() * 4L
        if (byteCountLong <= 0L || byteCountLong > dst.size.toLong()) return false
        val byteCount = byteCountLong.toInt()

        bindFboArgs[1] = fboId
        glApi.glBindFramebuffer.invokeVoid(bindFboArgs)
        glApi.opengl32.glPixelStorei(GL_PACK_ALIGNMENT, 1)

        if (isUsingPbo && glApi.pboAvailable && pboIds[0] != 0 && pboIds[1] != 0) {
            val writeIdx = pboIndex
            val readIdx = 1 - pboIndex

            if (!pboPrimed) {
                // Frame 0: return immediately via synchronous read AND prime PBO[writeIdx] for pipelining,
                // releasing the temporary sync buffer immediately so PBO mode keeps zero extra 4K staging RAM.
                val syncOk = readSyncLocked(width, height, dst, byteCount, retainBuffer = false)
                bindPboArgs[1] = pboIds[writeIdx]
                glApi.glBindBuffer!!.invokeVoid(bindPboArgs)
                glApi.opengl32.glReadPixels(0, 0, width, height, GL_BGRA, GL_UNSIGNED_BYTE, Pointer.NULL)
                bindPboArgs[1] = 0
                glApi.glBindBuffer.invokeVoid(bindPboArgs)
                glApi.opengl32.glFlush()
                pboPrimed = true
                pboIndex = readIdx
                return syncOk
            }

            bindPboArgs[1] = pboIds[writeIdx]
            glApi.glBindBuffer!!.invokeVoid(bindPboArgs)
            glApi.opengl32.glReadPixels(0, 0, width, height, GL_BGRA, GL_UNSIGNED_BYTE, Pointer.NULL)
            // Kick off asynchronous DMA readback immediately so unfocused frames do not stall.
            glApi.opengl32.glFlush()

            bindPboArgs[1] = pboIds[readIdx]
            glApi.glBindBuffer.invokeVoid(bindPboArgs)
            val mapped = try {
                glApi.glMapBuffer!!.invokePointer(mapPboReadArgs)
            } catch (_: Throwable) {
                null
            }

            val copied = if (mapped != null) {
                try {
                    mapped.read(0L, dst, 0, byteCount)
                    true
                } catch (_: Throwable) {
                    false
                } finally {
                    try {
                        glApi.glUnmapBuffer!!.invokeInt(unmapPboArgs)
                    } catch (_: Throwable) {}
                }
            } else {
                false
            }

            bindPboArgs[1] = 0
            glApi.glBindBuffer.invokeVoid(bindPboArgs)
            pboIndex = readIdx

            if (copied) return true
            return readSyncLocked(width, height, dst, byteCount)
        }

        return readSyncLocked(width, height, dst, byteCount)
    }

    private fun readSyncLocked(
        width: Int,
        height: Int,
        dst: ByteArray,
        byteCount: Int,
        retainBuffer: Boolean = true
    ): Boolean {
        val neededSize = byteCount.toLong()
        val existing = readFallbackMem
        val reusable = existing != null && existing.size() >= neededSize
        val mem = if (reusable) {
            existing!!
        } else {
            if (retainBuffer) {
                try { existing?.close() } catch (_: Throwable) {}
            }
            try {
                Memory(neededSize).also {
                    if (retainBuffer) readFallbackMem = it
                }
            } catch (_: Throwable) {
                return false
            }
        }
        return try {
            glApi.opengl32.glReadPixels(0, 0, width, height, GL_BGRA, GL_UNSIGNED_BYTE, mem)
            mem.read(0L, dst, 0, byteCount)
            true
        } catch (_: Throwable) {
            false
        } finally {
            if (!retainBuffer && !reusable) {
                try { mem.close() } catch (_: Throwable) {}
            }
        }
    }

    private fun deletePbos() {
        if (pboIds[0] != 0 || pboIds[1] != 0) {
            try {
                Memory(8L).use { mem ->
                    mem.setInt(0L, pboIds[0])
                    mem.setInt(4L, pboIds[1])
                    glApi.glDeleteBuffers?.invokeVoid(arrayOf<Any>(2, mem))
                }
            } catch (_: Throwable) {}
            pboIds[0] = 0
            pboIds[1] = 0
        }
        pboPrimed = false
        pboIndex = 0
    }

    private fun deleteTargetResources() {
        deletePbos()
        if (textureId != 0) {
            try {
                Memory(4L).use { mem ->
                    mem.setInt(0L, textureId)
                    glApi.opengl32.glDeleteTextures(1, mem)
                }
            } catch (_: Throwable) {}
            textureId = 0
        }
        if (fboId != 0) {
            try {
                Memory(4L).use { mem ->
                    mem.setInt(0L, fboId)
                    glApi.glDeleteFramebuffers.invokeVoid(arrayOf<Any>(1, mem))
                }
            } catch (_: Throwable) {}
            fboId = 0
        }
        try { readFallbackMem?.close() } catch (_: Throwable) {}
        readFallbackMem = null
        targetWidth = 0
        targetHeight = 0
    }

    /**
     * Releases all GL/WGL objects and destroys the hidden dummy window.
     * MUST execute on the owning render thread.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            glApi.opengl32.wglMakeCurrent(hdc, hglrc)
        } catch (_: Throwable) {}
        deleteTargetResources()
        try {
            glApi.opengl32.wglMakeCurrent(null, null)
        } catch (_: Throwable) {}
        try {
            glApi.opengl32.wglDeleteContext(hglrc)
        } catch (_: Throwable) {}
        try {
            User32.INSTANCE.ReleaseDC(hwnd, hdc)
        } catch (_: Throwable) {}
        try {
            User32.INSTANCE.DestroyWindow(hwnd)
        } catch (_: Throwable) {}
    }

    companion object {
        private const val DUMMY_CLASS_NAME = "ClotubeMpvWglDummy"
        private const val CS_OWNDC = 0x0020
        private const val WS_POPUP = 0x80000000.toInt()
        private const val ERROR_CLASS_ALREADY_EXISTS = 1410

        private const val PFD_DOUBLEBUFFER = 0x00000001
        private const val PFD_DRAW_TO_WINDOW = 0x00000004
        private const val PFD_SUPPORT_OPENGL = 0x00000020
        private const val PFD_TYPE_RGBA = 0.toByte()

        private const val WGL_CONTEXT_MAJOR_VERSION_ARB = 0x2091
        private const val WGL_CONTEXT_MINOR_VERSION_ARB = 0x2092
        private const val WGL_CONTEXT_PROFILE_MASK_ARB = 0x9126
        private const val WGL_CONTEXT_CORE_PROFILE_BIT_ARB = 0x0001
        private const val WGL_CONTEXT_COMPATIBILITY_PROFILE_BIT_ARB = 0x0002

        private const val GL_RENDERER = 0x1F01
        private const val GL_VERSION = 0x1F02
        private const val GL_TEXTURE_2D = 0x0DE1
        private const val GL_TEXTURE_MIN_FILTER = 0x2801
        private const val GL_TEXTURE_MAG_FILTER = 0x2800
        private const val GL_TEXTURE_WRAP_S = 0x2802
        private const val GL_TEXTURE_WRAP_T = 0x2803
        private const val GL_LINEAR = 0x2601
        private const val GL_CLAMP_TO_EDGE = 0x812F
        private const val GL_RGBA8 = 0x8058
        private const val GL_RGBA = 0x1908
        private const val GL_BGRA = 0x80E1
        private const val GL_UNSIGNED_BYTE = 0x1401
        private const val GL_PACK_ALIGNMENT = 0x0D05
        private const val GL_FRAMEBUFFER = 0x8D40
        private const val GL_COLOR_ATTACHMENT0 = 0x8CE0
        private const val GL_FRAMEBUFFER_COMPLETE = 0x8CD5
        private const val GL_PIXEL_PACK_BUFFER = 0x88EB
        private const val GL_STREAM_READ = 0x88E1
        private const val GL_READ_ONLY = 0x88B8

        private val classLock = Any()
        private var classRegistered = false
        private val versionRegex = Regex("""(\d+)\.(\d+)""")

        // Strong reference keeps the window procedure alive for the lifetime of the JVM
        private val dummyWndProc = WinUser.WindowProc { hwnd, uMsg, wParam, lParam ->
            User32.INSTANCE.DefWindowProc(hwnd, uMsg, wParam, lParam)
        }

        private val gdi32: Gdi32Wgl by lazy {
            Native.load("gdi32", Gdi32Wgl::class.java)
        }
        private val opengl32: OpenGl32 by lazy {
            Native.load("opengl32", OpenGl32::class.java)
        }
        private val kernel32Ext: Kernel32Ext by lazy {
            Native.load("kernel32", Kernel32Ext::class.java)
        }
        private val opengl32Module: HMODULE by lazy {
            Kernel32.INSTANCE.GetModuleHandle("opengl32.dll")
                ?: throw IllegalStateException("opengl32.dll module handle unavailable")
        }

        /**
         * Creates a hidden 1x1 WGL OpenGL context current on the calling thread.
         * Throws [IllegalStateException] if hardware GL >= 2.1 or required FBO entry points are unavailable.
         */
        fun create(): WglOffscreenContext {
            val hInstance = Kernel32.INSTANCE.GetModuleHandle(null)
            ensureDummyClassRegistered(hInstance)

            val hwnd = User32.INSTANCE.CreateWindowEx(
                0,
                DUMMY_CLASS_NAME,
                "",
                WS_POPUP,
                0,
                0,
                1,
                1,
                null,
                null,
                hInstance,
                null
            ) ?: throw IllegalStateException("CreateWindowEx failed for hidden WGL window")

            var hdc: HDC? = null
            var hglrc: Pointer? = null
            try {
                hdc = User32.INSTANCE.GetDC(hwnd)
                    ?: throw IllegalStateException("GetDC failed for hidden WGL window")

                Memory(40L).use { pfd ->
                    pfd.setShort(0L, 40.toShort())
                    pfd.setShort(2L, 1.toShort())
                    pfd.setInt(4L, PFD_DRAW_TO_WINDOW or PFD_SUPPORT_OPENGL or PFD_DOUBLEBUFFER)
                    pfd.setByte(8L, PFD_TYPE_RGBA)
                    pfd.setByte(9L, 32.toByte())
                    pfd.setByte(23L, 8.toByte())

                    val pixelFormat = gdi32.ChoosePixelFormat(hdc, pfd)
                    if (pixelFormat == 0) {
                        throw IllegalStateException("ChoosePixelFormat returned 0")
                    }
                    if (!gdi32.SetPixelFormat(hdc, pixelFormat, pfd)) {
                        throw IllegalStateException("SetPixelFormat($pixelFormat) failed")
                    }
                }

                val legacyCtx = opengl32.wglCreateContext(hdc)
                    ?: throw IllegalStateException("wglCreateContext returned null")
                hglrc = legacyCtx
                if (!opengl32.wglMakeCurrent(hdc, legacyCtx)) {
                    throw IllegalStateException("wglMakeCurrent failed for legacy GL context")
                }

                // Attempt OpenGL 3.3 Compatibility (then Core); keep legacy context if rejected
                val upgradedCtx = tryUpgradeContext(hdc)
                if (upgradedCtx != null) {
                    if (opengl32.wglMakeCurrent(hdc, upgradedCtx)) {
                        try { opengl32.wglDeleteContext(legacyCtx) } catch (_: Throwable) {}
                        hglrc = upgradedCtx
                    } else {
                        try { opengl32.wglDeleteContext(upgradedCtx) } catch (_: Throwable) {}
                        opengl32.wglMakeCurrent(hdc, legacyCtx)
                    }
                }

                val renderer = opengl32.glGetString(GL_RENDERER)?.getString(0L, "UTF-8").orEmpty()
                val version = opengl32.glGetString(GL_VERSION)?.getString(0L, "UTF-8").orEmpty()
                if (renderer.contains("GDI Generic", ignoreCase = true) ||
                    renderer.contains("Microsoft Corporation", ignoreCase = true)
                ) {
                    throw IllegalStateException("Software GDI Generic GL renderer detected: $renderer")
                }

                val versionMatch = versionRegex.find(version)
                val major = versionMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val minor = versionMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
                if (major < 2 || (major == 2 && minor < 1)) {
                    throw IllegalStateException("OpenGL version '$version' is below required 2.1")
                }

                // Ensure opengl32Module is resolved after opengl32.dll is loaded
                opengl32Module
                // Prevent hidden dummy context from ever blocking on vsync
                optionalGlFunction("wglSwapIntervalEXT")?.let { swapIntervalFn ->
                    try {
                        swapIntervalFn.invokeInt(arrayOf<Any>(0))
                    } catch (_: Throwable) {}
                }
                val procAddrFn = MpvOpenGlGetProcAddressFn { _, name -> resolveProcAddress(name) }

                val glGenFbo = requireGlFunction("glGenFramebuffers")
                val glBindFbo = requireGlFunction("glBindFramebuffer")
                val glFboTex2D = requireGlFunction("glFramebufferTexture2D")
                val glCheckFbo = requireGlFunction("glCheckFramebufferStatus")
                val glDeleteFbo = requireGlFunction("glDeleteFramebuffers")

                val glGenBuf = optionalGlFunction("glGenBuffers")
                val glBindBuf = optionalGlFunction("glBindBuffer")
                val glBufData = optionalGlFunction("glBufferData")
                val glMapBuf = optionalGlFunction("glMapBuffer")
                val glUnmapBuf = optionalGlFunction("glUnmapBuffer")
                val glDeleteBuf = optionalGlFunction("glDeleteBuffers")

                val bindings = GlBindings(
                    opengl32 = opengl32,
                    glGenFramebuffers = glGenFbo,
                    glBindFramebuffer = glBindFbo,
                    glFramebufferTexture2D = glFboTex2D,
                    glCheckFramebufferStatus = glCheckFbo,
                    glDeleteFramebuffers = glDeleteFbo,
                    glGenBuffers = glGenBuf,
                    glBindBuffer = glBindBuf,
                    glBufferData = glBufData,
                    glMapBuffer = glMapBuf,
                    glUnmapBuffer = glUnmapBuf,
                    glDeleteBuffers = glDeleteBuf,
                    mpvGetProcAddressFn = procAddrFn
                )

                val initSize = MpvOpenGlInitParams.nativeSize()
                val fboSize = MpvOpenGlFbo.nativeSize()
                println(
                    "[WglOffscreenContext] Ready renderer='$renderer' version='$version' pbo=${bindings.pboAvailable} MpvOpenGlInitParams=${initSize}B MpvOpenGlFbo=${fboSize}B"
                )

                return WglOffscreenContext(
                    hwnd = hwnd,
                    hdc = hdc,
                    hglrc = hglrc,
                    glApi = bindings,
                    rendererName = renderer,
                    glVersion = version,
                    isUsingPbo = bindings.pboAvailable
                )
            } catch (t: Throwable) {
                try { opengl32.wglMakeCurrent(null, null) } catch (_: Throwable) {}
                if (hglrc != null) {
                    try { opengl32.wglDeleteContext(hglrc) } catch (_: Throwable) {}
                }
                if (hdc != null) {
                    try { User32.INSTANCE.ReleaseDC(hwnd, hdc) } catch (_: Throwable) {}
                }
                try { User32.INSTANCE.DestroyWindow(hwnd) } catch (_: Throwable) {}
                throw t
            }
        }

        private fun ensureDummyClassRegistered(hInstance: HMODULE?) {
            synchronized(classLock) {
                if (classRegistered) return
                val wc = WinUser.WNDCLASSEX().apply {
                    cbSize = size()
                    style = CS_OWNDC
                    lpfnWndProc = dummyWndProc
                    this.hInstance = hInstance
                    lpszClassName = DUMMY_CLASS_NAME
                }
                val atom = User32.INSTANCE.RegisterClassEx(wc)
                if (atom.toInt() == 0) {
                    val err = Kernel32.INSTANCE.GetLastError()
                    if (err != ERROR_CLASS_ALREADY_EXISTS) {
                        throw IllegalStateException("RegisterClassEx failed (error=$err)")
                    }
                }
                classRegistered = true
            }
        }

        private fun tryUpgradeContext(hdc: HDC): Pointer? {
            val createAttribsPtr = resolveProcAddress("wglCreateContextAttribsARB") ?: return null
            val createAttribsFn = Function.getFunction(createAttribsPtr, Function.ALT_CONVENTION)
            val profiles = intArrayOf(
                WGL_CONTEXT_COMPATIBILITY_PROFILE_BIT_ARB,
                WGL_CONTEXT_CORE_PROFILE_BIT_ARB
            )
            for (profileBit in profiles) {
                val attribs = intArrayOf(
                    WGL_CONTEXT_MAJOR_VERSION_ARB, 3,
                    WGL_CONTEXT_MINOR_VERSION_ARB, 3,
                    WGL_CONTEXT_PROFILE_MASK_ARB, profileBit,
                    0
                )
                val ctx = try {
                    createAttribsFn.invokePointer(arrayOf<Any?>(hdc, null, attribs))
                } catch (_: Throwable) {
                    null
                }
                if (ctx != null && ctx != Pointer.NULL) {
                    return ctx
                }
            }
            return null
        }

        private fun resolveProcAddress(name: String?): Pointer? {
            if (name.isNullOrBlank()) return null
            val wglPtr = try {
                opengl32.wglGetProcAddress(name)
            } catch (_: Throwable) {
                null
            }
            if (!isInvalidWglPointer(wglPtr)) {
                return wglPtr
            }
            val kPtr = try {
                kernel32Ext.GetProcAddress(opengl32Module, name)
            } catch (_: Throwable) {
                null
            }
            return if (!isInvalidWglPointer(kPtr)) kPtr else null
        }

        private fun isInvalidWglPointer(ptr: Pointer?): Boolean {
            if (ptr == null || ptr == Pointer.NULL) return true
            val addr = Pointer.nativeValue(ptr)
            return addr == 0L || addr == 1L || addr == 2L || addr == 3L || addr == -1L
        }

        private fun requireGlFunction(name: String): Function {
            val ptr = resolveProcAddress(name)
                ?: throw IllegalStateException("Required OpenGL entry point missing: $name")
            return Function.getFunction(ptr, Function.ALT_CONVENTION)
        }

        private fun optionalGlFunction(name: String): Function? {
            val ptr = resolveProcAddress(name) ?: return null
            return Function.getFunction(ptr, Function.ALT_CONVENTION)
        }
    }
}
