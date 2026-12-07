package com.lagradost.runtime.dex

import com.googlecode.dex2jar.ir.IrMethod
import com.googlecode.dex2jar.ir.Trap
import com.googlecode.dex2jar.ir.expr.Exprs
import com.googlecode.dex2jar.ir.expr.Local
import com.googlecode.dex2jar.ir.stmt.AssignStmt
import com.googlecode.dex2jar.ir.stmt.LabelStmt
import com.googlecode.dex2jar.ir.stmt.Stmt
import com.googlecode.dex2jar.ir.stmt.Stmts
import com.googlecode.dex2jar.ir.ts.Cfg
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.runtime.loader.PluginBytecodeTransformer
import com.lagradost.runtime.loader.PluginDexTranspiler
import com.lagradost.runtime.security.PluginSecurityVerifier
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.InsnNode
import org.objectweb.asm.tree.LabelNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.TableSwitchInsnNode
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.net.URLClassLoader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.security.MessageDigest
import java.util.BitSet
import java.util.zip.Adler32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class LowMemTranspilerOptimizationTest {

    @TempDir
    lateinit var tempDir: Path

    private var prevDataDir: String? = null

    @BeforeEach
    fun setup() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        System.setProperty("cloudstream.data.dir", tempDir.toFile().absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
    }

    @AfterEach
    fun teardown() {
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
    }

    /**
     * Independent naive full-scan fixpoint solver matching the pre-optimization transfer function
     * to verify bit-for-bit equivalence of the worklist + deduplicated edge solver.
     */
    private fun solveReferenceNaive(l: LowMemLiveness): Array<BitSet> {
        val n = l.stmts.size
        val expected = Array(n) { BitSet(l.localCount) }
        val cur = BitSet(l.localCount)
        val scratch = BitSet(l.localCount)
        var changed = true
        while (changed) {
            changed = false
            for (i in n - 1 downTo 0) {
                cur.clear()
                for (t in l.normalSuccs[i]) {
                    val mask = l.phiMask[t]
                    if (mask == null) {
                        cur.or(expected[t])
                    } else {
                        scratch.clear()
                        scratch.or(expected[t])
                        scratch.andNot(mask)
                        cur.or(scratch)
                    }
                }
                l.extraNormalOut[i]?.let { cur.or(it) }
                if (l.def[i] >= 0) cur.clear(l.def[i])
                for (h in l.excSuccs[i]) {
                    val mask = l.phiMask[h]
                    if (mask == null) {
                        cur.or(expected[h])
                    } else {
                        scratch.clear()
                        scratch.or(expected[h])
                        scratch.andNot(mask)
                        cur.or(scratch)
                    }
                }
                l.extraExcOut[i]?.let { cur.or(it) }
                for (u in l.uses[i]) cur.set(u)
                cur.and(l.present[i])
                if (cur != expected[i]) {
                    expected[i].clear()
                    expected[i].or(cur)
                    changed = true
                }
            }
        }
        return expected
    }

    @Test
    fun `worklist LowMemLiveness matches naive solver bit-for-bit across duplicate switch targets traps and phis`() {
        val method = IrMethod().apply {
            isStatic = true
            owner = "Lcom/example/SwitchAndTrap;"
            name = "run"
            args = arrayOf("I")
            ret = "I"
        }
        val a = Exprs.nLocal(0, "a").apply { valueType = "I" }
        val b = Exprs.nLocal(1, "b").apply { valueType = "I" }
        val c = Exprs.nLocal(2, "c").apply { valueType = "I" }
        val d = Exprs.nLocal(3, "d").apply { valueType = "I" }
        val exLocal = Exprs.nLocal(4, "ex").apply { valueType = "Ljava/lang/Throwable;" }
        method.locals.addAll(listOf(a, b, c, d, exLocal))

        val lSwitch = LabelStmt()
        val lCase0 = LabelStmt()
        val lDefault = LabelStmt()
        val lLoop = LabelStmt()
        val lCatch = LabelStmt()
        val lExit = LabelStmt()

        val phiJoin = Stmts.nAssign(d, Exprs.nPhi(a, c))
        lExit.phis = mutableListOf(phiJoin)
        method.phiLabels = mutableListOf(lExit)

        val tryStart = Stmts.nAssign(b, Exprs.nParameterRef("I", 0))
        val assignA0 = Stmts.nAssign(a, Exprs.nInt(10))
        val assignInTry = Stmts.nAssign(a, Exprs.nAdd(a, b, "I"))
        val gotoLoop = Stmts.nGoto(lLoop)

        method.stmts.add(tryStart)
        method.stmts.add(assignA0)
        method.stmts.add(lSwitch)
        // Duplicate targets in switch verify edge deduplication without losing liveness.
        method.stmts.add(Stmts.nTableSwitch(b, 0, arrayOf(lCase0, lDefault, lDefault, lDefault), lDefault))
        method.stmts.add(lCase0)
        method.stmts.add(assignInTry)
        method.stmts.add(Stmts.nGoto(lExit))
        method.stmts.add(lDefault)
        method.stmts.add(Stmts.nAssign(c, Exprs.nAdd(b, Exprs.nInt(1), "I")))
        method.stmts.add(lLoop)
        method.stmts.add(Stmts.nIf(Exprs.nGt(c, Exprs.nInt(0), "I"), gotoLoop.target))
        method.stmts.add(Stmts.nGoto(lExit))
        method.stmts.add(lCatch)
        method.stmts.add(Stmts.nIdentity(exLocal, Exprs.nExceptionRef("Ljava/lang/Throwable;")))
        // Uses `a` (before assignInTry completed!) to exercise excEdge clearing discipline.
        method.stmts.add(Stmts.nAssign(c, Exprs.nAdd(a, Exprs.nInt(99), "I")))
        method.stmts.add(lExit)
        method.stmts.add(Stmts.nReturn(d))

        method.traps.add(Trap(lCase0, lDefault, arrayOf(lCatch), arrayOf("Ljava/lang/Throwable;")))

        val localCount = Cfg.reIndexLocal(method)
        Cfg.createCFG(method)
        val merges = mutableListOf<LowMemLiveness.Merge>()
        val created = LowMemLiveness.buildTree(method, merges)
        val liveness = LowMemLiveness.index(method, localCount, created)
        liveness.addNormalOut(liveness.stmts.indices.first(), a.lsIndex)
        liveness.addExcOut(LowMemLiveness.node(assignInTry).idx, b.lsIndex)

        val expected = solveReferenceNaive(liveness)
        liveness.solve()

        for (i in liveness.stmts.indices) {
            assertEquals(expected[i], liveness.liveIn[i], "Mismatch at stmt $i (${liveness.stmts[i].st})")
        }
    }

    @Test
    fun `large coroutine-like state machine completes UnSSA and aggressive RegAssign cleanly and fast`() {
        val caseCount = 600
        val method = IrMethod().apply {
            isStatic = true
            owner = "Lcom/example/BigCoroutine;"
            name = "invokeSuspend"
            args = arrayOf("I")
            ret = "I"
        }

        val stateLocal = Local(0).apply { valueType = "I" }
        val accLocal = Local(1).apply { valueType = "I" }
        method.locals.add(stateLocal)
        method.locals.add(accLocal)

        val loopHead = LabelStmt()
        val exitLabel = LabelStmt()
        val catchLabel = LabelStmt()
        val exLocal = Local(2).apply { valueType = "Ljava/lang/Throwable;" }
        method.locals.add(exLocal)

        val labels = Array(caseCount) { LabelStmt() }
        method.stmts.add(Stmts.nAssign(stateLocal, Exprs.nParameterRef("I", 0)))
        method.stmts.add(Stmts.nAssign(accLocal, Exprs.nInt(0)))
        method.stmts.add(loopHead)
        val sw = Stmts.nTableSwitch(stateLocal, 0, labels, exitLabel)
        method.stmts.add(sw)

        var nextIdx = 3
        for (k in 0 until caseCount) {
            val tmp = Local(nextIdx++).apply { valueType = "I" }
            method.locals.add(tmp)
            method.stmts.add(labels[k])
            val addStmt = Stmts.nAssign(tmp, Exprs.nAdd(accLocal, Exprs.nInt(k), "I"))
            method.stmts.add(addStmt)
            method.stmts.add(Stmts.nAssign(accLocal, tmp))
            method.stmts.add(Stmts.nAssign(stateLocal, Exprs.nInt(if (k + 1 < caseCount) k + 1 else -1)))
            method.stmts.add(Stmts.nGoto(loopHead))
        }
        method.stmts.add(catchLabel)
        method.stmts.add(Stmts.nIdentity(exLocal, Exprs.nExceptionRef("Ljava/lang/Throwable;")))
        method.stmts.add(Stmts.nReturn(accLocal))
        method.stmts.add(exitLabel)
        method.stmts.add(Stmts.nReturn(accLocal))
        method.traps.add(Trap(labels[0], catchLabel, arrayOf(catchLabel), arrayOf("Ljava/lang/Throwable;")))

        val startMs = System.currentTimeMillis()
        LowMemUnSSATransformer().transform(method)
        LowMemRegAssignTransformer(true).transform(method)
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue(elapsedMs < 5_000L, "Expected large state machine transform to be fast, took ${elapsedMs}ms")
        // Verify aggressive coalescing reused registers aggressively instead of assigning 600 distinct slots.
        val distinctSlots = method.locals.map { it.lsIndex }.toSet()
        assertTrue(distinctSlots.size < 20, "Expected aggressive slot reuse, got ${distinctSlots.size} slots")
    }

    @Test
    fun `DexConverter single-pass pipeline strips unresolved android call stamps version and loads cleanly`() {
        val dexBytes = AndroidStubDexFixture.buildDexCallingMissingAndroidApi()
        val cs3File = tempDir.resolve("single-pass-test.cs3").toFile()
        ZipOutputStream(FileOutputStream(cs3File)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(
                """{"name":"SinglePass","internalName":"SinglePass","pluginClassName":"com.example.SinglePassPlugin","version":1}"""
                    .toByteArray(),
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(dexBytes)
            zos.closeEntry()
        }

        val info = PluginDexTranspiler.transpileOrVerify(cs3File, forceBypassSecurity = true)
        assertTrue(info.jarToLoad.exists() && info.jarToLoad.length() > 0)
        assertTrue(PluginDexTranspiler.checkJarHasTransformerVersion(info.jarToLoad))
        PluginSecurityVerifier.verifyJar(info.jarToLoad, info.internalName, isTrusted = true)

        ZipFile(info.jarToLoad).use { zip ->
            val entry = zip.getEntry("META-INF/shadowui.version")
            val version = zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8).trim()
            assertEquals(PluginBytecodeTransformer.CACHE_VERSION, version)
        }

        URLClassLoader(arrayOf(info.jarToLoad.toURI().toURL()), this::class.java.classLoader).use { loader ->
            val clazz = loader.loadClass("com.example.SinglePassPlugin")
            val inst = clazz.getDeclaredConstructor().newInstance()
            val m = clazz.getMethod("getToken")
            assertEquals("", m.invoke(inst))
        }
    }

    @Test
    fun `DexConverter codeSize fallback detects oversized TableSwitch even with few InsnList nodes`() {
        val mn = MethodNode(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "bigSwitch", "(I)I", null, null)
        val lbl = LabelNode(Label())
        val targets = Array(20_000) { lbl }
        mn.instructions.add(InsnNode(Opcodes.ICONST_0))
        mn.instructions.add(TableSwitchInsnNode(0, 19_999, lbl, *targets))
        mn.instructions.add(lbl)
        mn.instructions.add(InsnNode(Opcodes.IRETURN))

        val measured = DexConverter.codeSize(mn)
        assertTrue(measured > 65535, "Expected 20k-entry tableswitch to measure > 65535 bytes, got $measured")
    }

    /** Builds a valid DEX v035 class extending BasePlugin calling a nonexistent android/app API returning String. */
    private object AndroidStubDexFixture {
        fun buildDexCallingMissingAndroidApi(): ByteArray {
            val strings = listOf(
                "<init>", // 0
                "L", // 1 (shorty for ()String)
                "Landroid/app/NonExistentAndroidApi;", // 2
                "Lcom/example/SinglePassPlugin;", // 3
                "Lcom/lagradost/cloudstream3/plugins/Plugin;", // 4
                "Ljava/lang/String;", // 5
                "V", // 6
                "getToken", // 7
            )
            // type_ids sorted by string index: 0=Missing(2), 1=SinglePassPlugin(3), 2=Plugin(4), 3=String(5), 4=V(6)
            val types = listOf(2, 3, 4, 5, 6)

            val headerSize = 0x70
            val strIdsOff = headerSize
            val typeIdsOff = strIdsOff + strings.size * 4
            val protoIdsOff = typeIdsOff + types.size * 4
            val methodIdsOff = protoIdsOff + 2 * 12
            val classDefsOff = methodIdsOff + 4 * 8
            val dataOff = classDefsOff + 1 * 32

            val data = ByteArrayOutputStream()
            fun align4() {
                while ((dataOff + data.size()) % 4 != 0) data.write(0)
            }
            fun currentOff() = dataOff + data.size()
            fun writeU16(out: ByteArrayOutputStream, v: Int) {
                out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
            }
            fun writeU32(out: ByteArrayOutputStream, v: Int) {
                out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
                out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
            }
            fun writeUleb128(out: ByteArrayOutputStream, value: Int) {
                var v = value
                do {
                    var b = v and 0x7F
                    v = v ushr 7
                    if (v != 0) b = b or 0x80
                    out.write(b)
                } while (v != 0)
            }

            fun writeCodeItem(regs: Int, ins: Int, outs: Int, insns: List<Int>): Int {
                align4()
                val off = currentOff()
                writeU16(data, regs); writeU16(data, ins); writeU16(data, outs)
                writeU16(data, 0); writeU32(data, 0); writeU32(data, insns.size)
                insns.forEach { writeU16(data, it) }
                return off
            }

            // method 3 = Plugin.<init>()V
            val initCodeOff = writeCodeItem(1, 1, 1, listOf(0x1070, 0x0003, 0x0000, 0x000E))
            val firstCodeOff = initCodeOff
            // method 0 = NonExistentAndroidApi.getToken()Ljava/lang/String; -> invoke-static {},0 ; move-result-object v0 ; return-object v0
            val getTokenCodeOff = writeCodeItem(1, 1, 0, listOf(0x0071, 0x0000, 0x0000, 0x000C, 0x0011))

            val stringDataOffsets = IntArray(strings.size)
            strings.forEachIndexed { idx, s ->
                stringDataOffsets[idx] = currentOff()
                val utf8 = s.toByteArray(Charsets.UTF_8)
                writeUleb128(data, s.length)
                data.write(utf8); data.write(0)
            }

            val classDataOff = currentOff()
            writeUleb128(data, 0) // static_fields
            writeUleb128(data, 0) // instance_fields
            writeUleb128(data, 1) // direct_methods
            writeUleb128(data, 1) // virtual_methods
            // direct 0: method 1 (SinglePassPlugin.<init>)
            writeUleb128(data, 1); writeUleb128(data, 0x10001); writeUleb128(data, initCodeOff)
            // virtual 0: method 2 (SinglePassPlugin.getToken)
            writeUleb128(data, 2); writeUleb128(data, 0x1); writeUleb128(data, getTokenCodeOff)

            align4()
            val mapOff = currentOff()
            val mapEntries = listOf(
                Triple(0x0000, 1, 0),
                Triple(0x0001, strings.size, strIdsOff),
                Triple(0x0002, types.size, typeIdsOff),
                Triple(0x0003, 2, protoIdsOff),
                Triple(0x0005, 4, methodIdsOff),
                Triple(0x0006, 1, classDefsOff),
                Triple(0x2001, 2, firstCodeOff),
                Triple(0x2002, strings.size, stringDataOffsets[0]),
                Triple(0x2000, 1, classDataOff),
                Triple(0x1000, 1, mapOff),
            )
            writeU32(data, mapEntries.size)
            mapEntries.forEach { (type, count, offset) ->
                writeU16(data, type); writeU16(data, 0); writeU32(data, count); writeU32(data, offset)
            }

            val dataBytes = data.toByteArray()
            val fileSize = dataOff + dataBytes.size
            val buf = ByteBuffer.allocate(fileSize).order(ByteOrder.LITTLE_ENDIAN)

            buf.put("dex\n035\u0000".toByteArray(Charsets.US_ASCII))
            buf.putInt(0); buf.put(ByteArray(20))
            buf.putInt(fileSize); buf.putInt(headerSize); buf.putInt(0x12345678)
            buf.putInt(0); buf.putInt(0); buf.putInt(mapOff)
            buf.putInt(strings.size); buf.putInt(strIdsOff)
            buf.putInt(types.size); buf.putInt(typeIdsOff)
            buf.putInt(2); buf.putInt(protoIdsOff)
            buf.putInt(0); buf.putInt(0)
            buf.putInt(4); buf.putInt(methodIdsOff)
            buf.putInt(1); buf.putInt(classDefsOff)
            buf.putInt(dataBytes.size); buf.putInt(dataOff)

            stringDataOffsets.forEach { buf.putInt(it) }
            types.forEach { buf.putInt(it) }
            // proto_ids sorted by (return_type_idx): 0=()String(ret=3, shorty=1), 1=()V(ret=4, shorty=6)
            buf.putInt(1); buf.putInt(3); buf.putInt(0)
            buf.putInt(6); buf.putInt(4); buf.putInt(0)
            // method_ids sorted by (class_idx, name_idx, proto_idx):
            // 0: MissingApi.getToken()String
            buf.putShort(0); buf.putShort(0); buf.putInt(7)
            // 1: SinglePassPlugin.<init>()V
            buf.putShort(1); buf.putShort(1); buf.putInt(0)
            // 2: SinglePassPlugin.getToken()String
            buf.putShort(1); buf.putShort(0); buf.putInt(7)
            // 3: Plugin.<init>()V
            buf.putShort(2); buf.putShort(1); buf.putInt(0)
            // class_def 0: SinglePassPlugin
            buf.putInt(1); buf.putInt(0x1); buf.putInt(2)
            buf.putInt(0); buf.putInt(-1); buf.putInt(0); buf.putInt(classDataOff); buf.putInt(0)

            buf.put(dataBytes)
            val raw = buf.array()
            val sha1 = MessageDigest.getInstance("SHA-1").apply { update(raw, 32, raw.size - 32) }.digest()
            System.arraycopy(sha1, 0, raw, 12, 20)
            val adler = Adler32().apply { update(raw, 12, raw.size - 12) }.value.toInt()
            ByteBuffer.wrap(raw, 8, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(adler)
            return raw
        }
    }
}
