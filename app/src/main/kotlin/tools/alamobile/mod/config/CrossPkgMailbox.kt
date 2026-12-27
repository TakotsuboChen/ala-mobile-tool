package tools.alamobile.mod.config

import android.os.Environment
import tools.alamobile.mod.util.Logger
import java.io.File
import java.security.MessageDigest

/**
 * 跨包"信箱"通道（2026-09-12 定案）：`/sdcard/Android/media/<游戏包>/`。
 *
 * **为什么是这个目录**（实机验证 + 官方文档）：
 * - `Android/data/<他包>/`：官方明文，AFA（MANAGE_EXTERNAL_STORAGE）也**排除**他包 ASD
 *   ——实机 `ENOENT`（内核直接隐藏路径）。
 * - `Android/media/<他包>/`：**不在受限区**。AFA 前 `EPERM`（路径真实存在、仅权限不足），
 *   AFA 后**可读可写**（实机验证：模块 App 写 36 字节 → 游戏进程读到同内容）。
 * - 游戏进程读**自己包**的 media 目录 = 同 uid 直读，**无需任何权限**。
 *
 * **为什么能绕开所有已知障碍**：
 * - 不经 AMS → ColorOS 启动管控（OplusAppStartupManager）用不上
 * - 不经组件拉起 → 游戏 stopped state（force-stop/划掉）也不影响
 * - 写侧是纯内核文件写 → 模块 App 之后死不死无所谓
 * - 读侧游戏直读自己目录 → 模块进程死不死无所谓
 *
 * **代价**：模块 App 需开一次「所有文件访问」（AFA）。这是唯一前置，且是系统标准
 * 入口（可被系统重置的概率远低于 ColorOS 的"关联启动"开关）。
 *
 * ⚠️ 写侧只在模块进程有效（ConfigActivity）；游戏进程写自己的目录也走这里。
 * 未授 AFA 时 write 返回 false，调用方静默降级到原有通道。
 */
object CrossPkgMailbox {

    private const val TAG = "AlaMobileTool"
    private const val DIR = "Android/media"

    /** 目标游戏包（仅共存版；官版已于 2026-10-18 停止维护）。 */
    val GAME_PACKAGES = listOf(
        "com.Takotsubo.AlamobileFormula",
    )

    /** 配置信箱文件名（每个游戏包各自一份）。 */
    const val CONFIG_FILE = "ala_tool_config.json"

    /** 登录态信箱文件名。 */
    const val AUTH_FILE = "paddock_auth.json"

    /** 模块已知最新版本缓存文件名（跨进程同步给游戏进程 ForceUpdateGate 0ms 秒判）。 */
    const val UPDATE_LATEST_FILE = "update_latest.json"

    /** 信箱文件路径：`/sdcard/Android/media/<pkg>/<name>`。 */
    fun file(pkg: String, name: String): File =
        File(Environment.getExternalStorageDirectory(), "$DIR/$pkg/$name")

    /**
     * 写信箱（模块进程写游戏包目录需 AFA；游戏进程写自己目录无需权限）。
     * @return true=写入成功
     */
    fun write(pkg: String, name: String, content: String): Boolean = try {
        val f = file(pkg, name)
        f.parentFile?.mkdirs()
        f.writeText(content)
        Logger.i(TAG, "Mailbox write OK $pkg/$name (${content.length}B)")
        true
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox write failed $pkg/$name: ${e::class.java.simpleName}: ${e.message}")
        false
    }

    /** 写二进制文件到信箱子路径（原子替换，供涂装密文与清单同步）。 */
    fun writeBytes(pkg: String, name: String, bytes: ByteArray): Boolean = try {
        val f = file(pkg, name)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.outputStream().use { it.write(bytes) }
        if (!tmp.renameTo(f)) {
            f.writeBytes(bytes)
            tmp.delete()
        }
        true
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox writeBytes failed $pkg/$name: ${e::class.java.simpleName}: ${e.message}")
        false
    }

    /** 原子写文本到信箱子路径。 */
    fun writeAtomic(pkg: String, name: String, content: String): Boolean =
        writeBytes(pkg, name, content.toByteArray(Charsets.UTF_8))

    /** 清空信箱下指定子目录内文件。 */
    fun clearSubdir(pkg: String, subdir: String): Boolean = try {
        val dir = file(pkg, subdir)
        if (dir.isDirectory) {
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
        true
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox clearSubdir failed $pkg/$subdir: ${e.message}")
        false
    }

    /** 返回信箱子路径文件长度；不存在/非普通文件返回 -1。 */
    fun fileLength(pkg: String, name: String): Long = try {
        val f = file(pkg, name)
        if (f.isFile) f.length() else -1L
    } catch (_: Throwable) {
        -1L
    }

    /** 返回信箱子路径文件最后修改时间戳；不存在/非普通文件返回 -1。 */
    fun lastModified(pkg: String, name: String): Long = try {
        val f = file(pkg, name)
        if (f.isFile) f.lastModified() else -1L
    } catch (_: Throwable) {
        -1L
    }

    /** 流式计算信箱子路径文件的真实 SHA-256（小写 64 hex）；不存在或读取失败返回 null。 */
    fun sha256Hex(pkg: String, name: String): String? = try {
        val f = file(pkg, name)
        if (!f.isFile) {
            null
        } else {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            f.inputStream().use { inp ->
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox sha256Hex failed $pkg/$name: ${e.message}")
        null
    }

    /**
     * 两阶段安全复制的第 1 步：把 `srcName` 流式复制到独立暂存路径 `stageName`，
     * 并在复制过程中实时计算写入字节的真实 SHA-256 返回；失败时自动清理暂存文件。
     */
    fun copyLocalToStageAndSha256(pkg: String, srcName: String, stageName: String): String? = try {
        val src = file(pkg, srcName)
        if (!src.isFile || src.length() == 0L) {
            null
        } else {
            val stage = file(pkg, stageName)
            stage.parentFile?.mkdirs()
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            src.inputStream().use { inp ->
                stage.outputStream().use { out ->
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox copyLocalToStage failed $pkg $srcName -> $stageName: ${e.message}")
        runCatching { file(pkg, stageName).delete() }
        null
    }

    /** 两阶段安全复制的第 2 步：将已校验的暂存文件原子提交到目标路径 `dstName`。 */
    fun commitStagedFile(pkg: String, stageName: String, dstName: String): Boolean = try {
        val stage = file(pkg, stageName)
        if (!stage.isFile || stage.length() == 0L) {
            false
        } else {
            val dst = file(pkg, dstName)
            dst.parentFile?.mkdirs()
            if (!stage.renameTo(dst)) {
                stage.copyTo(dst, overwrite = true)
                stage.delete()
            }
            true
        }
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox commitStagedFile failed $pkg $stageName -> $dstName: ${e.message}")
        false
    }

    /** 列出指定子目录下的直接文件名（非递归）。 */
    fun listSubdirFiles(pkg: String, subdir: String): List<String> = try {
        val dir = file(pkg, subdir)
        if (!dir.isDirectory) emptyList()
        else dir.listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()
    } catch (_: Throwable) {
        emptyList()
    }

    /** 在同一游戏包目录内原子复制本地文件（供 .aliv 增量复用）。 */
    fun copyLocal(pkg: String, srcName: String, dstName: String): Boolean = try {
        val src = file(pkg, srcName)
        if (!src.isFile) {
            false
        } else {
            val dst = file(pkg, dstName)
            if (src.canonicalPath == dst.canonicalPath) {
                true
            } else {
                dst.parentFile?.mkdirs()
                val tmp = File(dst.parentFile, dst.name + ".tmp")
                src.inputStream().use { inp ->
                    tmp.outputStream().use { out -> inp.copyTo(out) }
                }
                if (!tmp.renameTo(dst)) {
                    src.copyTo(dst, overwrite = true)
                    tmp.delete()
                }
                true
            }
        }
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox copyLocal failed $pkg $srcName -> $dstName: ${e.message}")
        false
    }

    /** 把任意本地文件原子复制到信箱（供 GameMirror 回填镜像文件）。 */
    fun copyFromFile(pkg: String, name: String, src: File): Boolean = try {
        if (!src.isFile || src.length() == 0L) {
            false
        } else {
            val dst = file(pkg, name)
            dst.parentFile?.mkdirs()
            val tmp = File(dst.parentFile, dst.name + ".tmp")
            src.inputStream().use { inp ->
                tmp.outputStream().use { out -> inp.copyTo(out) }
            }
            if (!tmp.renameTo(dst)) {
                src.copyTo(dst, overwrite = true)
                tmp.delete()
            }
            true
        }
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox copyFromFile failed $pkg $name: ${e.message}")
        false
    }

    /** 读信箱。文件不存在/无权限 → null。 */
    fun read(pkg: String, name: String): String? = try {
        val f = file(pkg, name)
        if (f.exists()) {
            val t = f.readText()
            Logger.i(TAG, "Mailbox read OK $pkg/$name (${t.length}B)")
            t
        } else {
            null
        }
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox read failed $pkg/$name: ${e::class.java.simpleName}: ${e.message}")
        null
    }

    /** 删信箱文件（登出/清态用）。 */
    fun clear(pkg: String, name: String): Boolean = try {
        val f = file(pkg, name)
        val ok = !f.exists() || f.delete()
        Logger.i(TAG, "Mailbox clear $pkg/$name → $ok")
        ok
    } catch (e: Throwable) {
        Logger.w(TAG, "Mailbox clear failed $pkg/$name: ${e.message}")
        false
    }
}
