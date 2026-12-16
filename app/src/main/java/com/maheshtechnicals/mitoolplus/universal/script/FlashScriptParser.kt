/*
 * Portions Copyright 2026 sid_imp (Leaf Flasher)
 * Licensed under the Apache License, Version 2.0
 */
package com.maheshtechnicals.mitoolplus.universal.script

import com.maheshtechnicals.mitoolplus.universal.fastboot.CommandPolicy

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.SequenceInputStream

object FlashScriptParser {

    /**
     * Normalizes a filename or partition name into its canonical partition stem.
     * Examples: "boot.img" -> "boot", "vendor_boot_a.img" -> "vendor_boot",
     * "super_empty.img" -> "super_empty", "preloader_raw.img" -> "preloader".
     */
    fun normalizePartitionStem(name: String): String {
        val noExt = name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringBeforeLast('.')
            .lowercase()
            .trim()
        val stem = noExt.removeSuffix("_a").removeSuffix("_b")
        return when {
            stem == "super_empty" || stem.startsWith("super_empty") || stem.endsWith("_super_empty") -> "super_empty"
            stem == "preloader_raw" || stem.startsWith("preloader") -> "preloader"
            stem in setOf("stock_lk", "lk_stock", "patched_lk", "lk_patched") -> "lk"
            else -> stem
        }
    }

    fun isWipeSuperTask(task: FlashTask): Boolean =
        CommandPolicy.normalize(task.rawCommandLine).substringBefore(' ') == "wipe-super"

    /**
     * Counts distinct target partitions being flashed (excludes wipe-super meta commands and avoids
     * doubling physical A+B slot targets such as boot_a + boot_b).
     */
    fun countUniquePartitions(tasks: List<FlashTask>): Int {
        return tasks
            .asSequence()
            .filter { it.type == TaskType.FLASH && !isWipeSuperTask(it) && it.partition.isNotBlank() }
            .map { normalizePartitionStem(it.partition) }
            .filter { it.isNotEmpty() }
            .distinct()
            .count()
    }

    /**
     * Patches Android Verified Boot (AVB 2.0 "AVB0") header byte 123 (flags LSB) in-place on a copy:
     * bit 0 (0x01) = HASHTREE_DISABLED (--disable-verity)
     * bit 1 (0x02) = VERIFICATION_DISABLED (--disable-verification)
     */
    fun patchVbmetaHeaderBytes(
        data: ByteArray,
        disableVerity: Boolean = true,
        disableVerification: Boolean = true
    ): ByteArray {
        if ((!disableVerity && !disableVerification) || data.size < 124) return data
        if (data[0] != 'A'.code.toByte() ||
            data[1] != 'V'.code.toByte() ||
            data[2] != 'B'.code.toByte() ||
            data[3] != '0'.code.toByte()
        ) {
            return data
        }
        var bits = 0
        if (disableVerity) bits = bits or 0x01
        if (disableVerification) bits = bits or 0x02
        val copy = data.copyOf()
        copy[123] = (copy[123].toInt() or bits).toByte()
        return copy
    }

    /**
     * Enables AVB disable-verity & disable-verification flags on vbmeta flash tasks
     * when the user opts to disable dm-verity verification (e.g. for Port ROMs).
     */
    fun applyVbmetaVerityOption(
        tasks: List<FlashTask>,
        disableVerityAndVerification: Boolean
    ): List<FlashTask> {
        if (!disableVerityAndVerification) return tasks
        return tasks.map { task ->
            if (task.type == TaskType.FLASH) {
                val stem = normalizePartitionStem(task.partition.ifBlank { task.fileName })
                if (stem == "vbmeta" || stem.startsWith("vbmeta_")) {
                    task.copy(disableVerity = true, disableVerification = true)
                } else {
                    task
                }
            } else {
                task
            }
        }
    }

    /**
     * Wraps a stream opener to apply AVB disable flags across the first 256 header bytes when
     * targeting a vbmeta image, without loading the whole file into memory.
     */
    fun wrapStreamWithAvbPatch(
        openStream: () -> InputStream?,
        disableVerity: Boolean,
        disableVerification: Boolean
    ): () -> InputStream? {
        if (!disableVerity && !disableVerification) return openStream
        return {
            val raw = openStream()
            if (raw == null) {
                null
            } else {
                val bis = if (raw is BufferedInputStream) raw else BufferedInputStream(raw, 8192)
                val headerBuf = ByteArray(256)
                var readCount = 0
                while (readCount < headerBuf.size) {
                    val n = bis.read(headerBuf, readCount, headerBuf.size - readCount)
                    if (n <= 0) break
                    readCount += n
                }
                val actualHeader = if (readCount == headerBuf.size) headerBuf else headerBuf.copyOf(readCount)
                val patchedHeader = patchVbmetaHeaderBytes(actualHeader, disableVerity, disableVerification)
                SequenceInputStream(ByteArrayInputStream(patchedHeader), bis)
            }
        }
    }

    private val KNOWN_LOGICAL_PARTITIONS = setOf(
        "system", "vendor", "product", "system_ext", "odm", "odm_dlkm", "vendor_dlkm",
        "system_dlkm", "mi_ext", "my_product", "my_stock", "my_region", "my_bigball",
        "my_carrier", "my_heytap", "my_engineering", "my_manifest", "my_company", "my_preload", "super"
    )

    internal fun isKnownLogicalName(partition: String): Boolean {
        val stem = partition.lowercase().removeSuffix("_a").removeSuffix("_b")
        return stem in KNOWN_LOGICAL_PARTITIONS || stem.startsWith("my_") || stem.endsWith("_dlkm")
    }

    data class ScriptCapabilities(
        val hasSlotSelection: Boolean = false,
        val hasFormatCommand: Boolean = false,
        val prefersDirectFastbootd: Boolean = false,
        val hasScriptWipePrompt: Boolean = false
    ) {
        val hidesFourWayWizard: Boolean get() = hasSlotSelection && hasFormatCommand
    }

    fun detectScriptCapabilities(tasks: List<FlashTask>, rawScript: String = ""): ScriptCapabilities {
        val wipePrompt = Regex("""\bformat_data\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawScript)
        return ScriptCapabilities(
            hasSlotSelection = tasks.any { it.type == TaskType.SET_ACTIVE || it.slot in setOf("a", "b") ||
                it.partition.endsWith("_a", true) || it.partition.endsWith("_b", true) },
            hasFormatCommand = wipePrompt || tasks.any {
                it.type == TaskType.WIPE ||
                    (it.type == TaskType.ERASE && normalizePartitionStem(it.partition) in setOf("userdata", "metadata")) ||
                    it.rawCommandLine.startsWith("fastboot format ", true)
            },
            prefersDirectFastbootd = FlashExecutor.requiresFastbootd(tasks) &&
                tasks.none { it.type == TaskType.FLASH && it.phase == FlashingPhase.FIRMWARE_BOOTLOADER },
            hasScriptWipePrompt = wipePrompt
        )
    }

    /**
     * Parses Windows .bat, .cmd or Bash / Termux .sh script content into structured FlashTask list.
     * Expands script variables and loops, removes PC driver checks, and preserves exact flashing sequence.
     */
    fun parseScript(scriptContent: String): List<FlashTask> {
        val lines = scriptContent.lines()
        val expandedLines = preprocessAndExpand(lines)

        val tasks = mutableListOf<FlashTask>()
        var taskId = 1

        for (line in expandedLines) {
            val task = parseCommandLine(line, taskId)
            if (task != null) {
                tasks.add(task)
                taskId++
            }
        }

        classifyPhases(tasks)
        return tasks
    }

    fun parseStream(stream: InputStream): List<FlashTask> {
        val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
        val lines = reader.readLines()
        return parseScript(lines.joinToString("\n"))
    }

    /**
     * Preprocesses script: extracts variable definitions, expands bash/bat loops,
     * strips functions definitions and ignores PC driver/management commands.
     */
    private fun preprocessAndExpand(lines: List<String>): List<String> {
        val variables = mutableMapOf<String, String>()
        val expanded = mutableListOf<String>()

        val assignment = Regex("""^(?:@?set\s+)?["']?([a-zA-Z_]\w*)=(.*?)["']?\s*$""", RegexOption.IGNORE_CASE)
        val reference = Regex("""\$\{([a-zA-Z_]\w*)\}|\$([a-zA-Z_]\w*)|%([a-zA-Z_]\w*)%|!([a-zA-Z_]\w*)!""")
        fun substituteVars(input: String, local: Map<String, String> = variables): String =
            reference.replace(input) { match ->
                val name = match.groupValues.drop(1).first { it.isNotEmpty() }
                local[name] ?: if (match.value.startsWith('%') || match.value.startsWith('!')) {
                    local[name.uppercase()] ?: match.value
                } else match.value
            }

        for (line in lines) {
            val match = assignment.matchEntire(line.trim()) ?: continue
            val name = match.groupValues[1]
            val value = substituteVars(match.groupValues[2].trim().trim('"', '\''))
            if (value.isNotBlank() && !value.startsWith('!') && !value.startsWith('%') &&
                !reference.containsMatchIn(value) && !value.contains("$(")
            ) {
                variables[name] = value
                if (line.trimStart().trimStart('@').startsWith("set ", true)) variables[name.uppercase()] = value
            }
        }
        variables.putIfAbsent("OTH", "a")
        variables.putIfAbsent("CUR", "b")

        val bashLoop = Regex("""for\s+([a-zA-Z_]\w*)\s+in\s+([^;]+);\s*do\b\s*(.*)""")
        val batchLoop = Regex("""for\s+%%([a-zA-Z0-9_]+)\s+in\s+\((.*?)\)\s+do\s+(.*)""", RegexOption.IGNORE_CASE)
        val dynamicLoop = Regex("""for\s+/f\b.*""", RegexOption.IGNORE_CASE)
        val separator = Regex("""[\s,]+""")
        val bashEnd = Regex(""";\s*done\s*$""")
        var index = 0
        var inFunction = false

        fun readBody(end: String): List<String> {
            val body = mutableListOf<String>()
            var depth = 1
            while (index < lines.size) {
                val line = lines[index++].trim()
                if (line == end) {
                    if (--depth == 0) return body
                } else if ((end == ")" && line.endsWith('(')) ||
                    (end == "done" && bashLoop.matches(line) && !bashEnd.containsMatchIn(line))
                ) depth++
                body.add(line)
            }
            return emptyList()
        }

        while (index < lines.size) {
            val line = lines[index++].trim()
            val control = line.trimStart('@')
            if (line.contains("() {") || (line.endsWith("()") && !line.equals("RebootFastbootD()", true))) {
                inFunction = true
                continue
            }
            if (inFunction) {
                if (line == "}") inFunction = false
                continue
            }
            if (dynamicLoop.matches(control)) {
                if (control.endsWith('(')) readBody(")")
                continue
            }
            val bash = bashLoop.matchEntire(control)
            val batch = batchLoop.matchEntire(control)
            val loop = bash ?: batch
            if (loop == null) {
                expanded.add(line)
                continue
            }
            val (variable, values, tail) = loop.destructured
            val body = when {
                batch != null && tail == "(" -> readBody(")")
                bash != null && bashEnd.containsMatchIn(tail) -> tail.replace(bashEnd, "").split(';')
                bash != null && tail.isBlank() -> readBody("done")
                else -> listOf(tail)
            }
            // NOTE: Nested or conditional blocks are unsupported. Never lift their commands into the outer plan.
            if (body.any { it == ")" || it == "done" || it.endsWith('(') || it.startsWith("for ", true) }) continue
            val items = substituteVars(values).trim().trim('"', '\'').split(separator)
                .filter { it.matches(Regex("""[A-Za-z0-9_.-]+""")) }
            for (item in items) for (instruction in body) {
                expanded.add(if (batch != null) {
                    instruction.replace("%%$variable", item, ignoreCase = true)
                } else substituteVars(instruction, variables + (variable to item)))
            }
        }

        // 3. Third pass: variable substitution and function call resolution
        val cleaned = mutableListOf<String>()
        for (line in expanded) {
            val t = substituteVars(line.trim())
            if ("%%" in t) continue

            // Convert Termux flash functions: FlashImageSilent "boot_a" "boot.img" -> fastboot flash boot_a boot.img
            val flashCallRegex = Regex("""FlashImage(?:Silent|Verbose)\s+["']?([^"'\s]+)["']?\s+["']?([^"'\s]+)["']?""")
            val flashMatch = flashCallRegex.find(t)
            if (flashMatch != null) {
                var part = flashMatch.groupValues[1]
                val img = flashMatch.groupValues[2]
                if (part.equals("preloader_a", ignoreCase = true) || part.equals("preloader_b", ignoreCase = true)) {
                    part = "preloader"
                }
                cleaned.add("fastboot flash $part $img")
                continue
            }

            if (t.equals("RebootFastbootD", ignoreCase = true) || t.equals("RebootFastbootD()", ignoreCase = true)) {
                cleaned.add("fastboot reboot fastboot")
                continue
            }

            cleaned.add(t)
        }

        return cleaned
    }

    fun parseCommandLine(rawLine: String, id: Int): FlashTask? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) return null

        // Strip comments
        if (trimmed.startsWith("#") ||
            trimmed.startsWith("::") ||
            trimmed.startsWith("rem", ignoreCase = true) ||
            trimmed.startsWith("@rem", ignoreCase = true) ||
            trimmed.startsWith("//")) {
            return null
        }

        // Strip shell noise, driver checks, pauses, pings, terminal echo
        val lower = trimmed.lowercase()
        if (lower.startsWith("@echo") ||
            lower.startsWith("echo.") ||
            lower.startsWith("echo ") ||
            lower == "echo" ||
            lower == "pause" ||
            lower.startsWith("pause ") ||
            lower == "cls" ||
            lower == "clear" ||
            lower.startsWith("title ") ||
            lower.startsWith("color ") ||
            lower.startsWith("pnputil") ||
            lower.startsWith("ping ") ||
            lower.startsWith("timeout ") ||
            lower.startsWith("sleep ") ||
            lower.startsWith("if ") ||
            lower.startsWith("goto ") ||
            lower.startsWith(":") ||
            lower.startsWith("exit") ||
            lower.startsWith("set ") ||
            lower.startsWith("setlocal") ||
            lower.startsWith("endlocal") ||
            lower.startsWith("cd ") ||
            lower.startsWith("path ") ||
            lower.startsWith("pkg ") ||
            lower.startsWith("apt ") ||
            lower.startsWith("git ") ||
            lower.startsWith("chmod ") ||
            (lower.startsWith("termux-") && !lower.startsWith("termux-fastboot")) ||
            lower.startsWith("read ") ||
            lower.startsWith("cat ") ||
            lower.startsWith("setupenvironment") ||
            lower.startsWith("updateprogress") ||
            lower.startsWith("checkdevice") ||
            lower.contains("fastboot devices") ||
            lower.contains("getvar max-download-size")) {
            return null
        }

        // Clean redirection and pipelines: e.g. >> log.txt 2>&1, | while ..., &
        var cleanLine = trimmed.replace("%~dp0", "", ignoreCase = true)
            .replace("`dirname $0`/", "")
            .replace("$(dirname $0)/", "")
            .replace("$(dirname \"$0\")/", "")
        cleanLine = cleanLine.replace(Regex("""\s*\d*>>?\s*(&\d+|"[^"]*"|'[^']*'|[^\s&|]+)"""), " ")
        val pipeIdx = cleanLine.indexOf('|')
        if (pipeIdx >= 0) {
            cleanLine = cleanLine.substring(0, pipeIdx)
        }
        val bgIdx = cleanLine.indexOf('&')
        if (bgIdx >= 0 && !cleanLine.contains("2>&1")) {
            cleanLine = cleanLine.substring(0, bgIdx)
        }
        cleanLine = cleanLine.trim()

        if (cleanLine.startsWith("@")) {
            cleanLine = cleanLine.substring(1).trim()
        }

        if ("%%" in cleanLine) return null
        val binary = Regex("""^("[^"]+"|'[^']+'|\S+)""").find(cleanLine)?.value ?: return null
        val token = binary.trim('"', '\'')
        val wrappers = setOf("%FASTBOOT%", "!FB!", "%FB%", "\$FASTBOOT_CMD", "\$FASTBOOT", "\$FB")
        val prefixed = token.contains("fastboot", true) || wrappers.any { it.equals(token, true) }
        if (prefixed) cleanLine = cleanLine.drop(binary.length).trim()
        return tokenizeAndBuildTask(id, cleanLine, prefixed)
    }

    private fun tokenizeAndBuildTask(id: Int, cmdLine: String, prefixed: Boolean): FlashTask? {
        val allTokens = tokenize(cmdLine)
        if (allTokens.isEmpty()) return null

        var disableVerity = false
        var disableVerification = false
        var slot: String? = null

        // Known fastboot action verbs
        val fastbootVerbs = setOf(
            "flash", "erase", "reboot", "reboot-fastboot", "reboot-bootloader",
            "reboot-recovery", "wipe-super", "set_active", "--set-active",
            "delete-logical-partition", "create-logical-partition", "resize-logical-partition",
            "snapshot-update", "oem", "flashing", "format", "reboot-edl", "-w"
        )

        // Find the action verb index
        var verbIndex = -1
        var verb = ""

        for (i in allTokens.indices) {
            val t = allTokens[i].lowercase()
            if (t in fastbootVerbs || t.startsWith("--set-active=")) {
                verbIndex = i
                verb = if (t.startsWith("--set-active=")) "--set-active" else t
                break
            }
        }

        if (verbIndex == -1 || (!prefixed && verbIndex != 0)) {
            return null
        }

        // Process options/flags anywhere before or after the verb
        val remainingArgs = mutableListOf<String>()
        var i = 0
        while (i < allTokens.size) {
            if (i == verbIndex) {
                val tokAtVerb = allTokens[i]
                if (tokAtVerb.startsWith("--set-active=", ignoreCase = true)) {
                    slot = tokAtVerb.substringAfter("=").trim()
                }
                i++
                continue
            }
            val tok = allTokens[i]
            when {
                tok == "--disable-verity" -> disableVerity = true
                tok == "--disable-verification" -> disableVerification = true
                tok.startsWith("--set-active=") -> {
                    slot = tok.removePrefix("--set-active=").trim()
                }
                tok.startsWith("--slot=") -> {
                    slot = tok.removePrefix("--slot=").trim()
                }
                tok == "--slot" && i + 1 < allTokens.size -> {
                    slot = allTokens[i + 1].trim()
                    i++
                }
                tok == "-s" && i + 1 < allTokens.size -> {
                    i++ // Skip serial argument
                }
                tok == "-S" && i + 1 < allTokens.size -> {
                    i++ // Skip max sparse size argument (e.g. -S 512M)
                }
                tok == "$*" || tok == "%*" || tok == "%1" || tok == "%2" || tok == "-u" || tok == "--skip-secondary" -> {
                    // Ignore shell/batch argument pass-throughs
                }
                else -> {
                    remainingArgs.add(tok)
                }
            }
            i++
        }

        val rawCommandLine = if (verb == "--set-active" && slot != null) "fastboot --set-active=$slot"
            else (listOf("fastboot", verb) + remainingArgs).joinToString(" ")
        if (remainingArgs.any { Regex("""[!%$]""").containsMatchIn(it) }) return null

        return when (verb) {
            "flash" -> {
                if (remainingArgs.isNotEmpty()) {
                    val partition = remainingArgs[0]
                    val fileToken = if (remainingArgs.size > 1) remainingArgs[1] else ""
                    val cleanFileName = extractFileName(fileToken)
                    FlashTask(
                        id = id,
                        type = TaskType.FLASH,
                        rawCommandLine = rawCommandLine,
                        partition = partition,
                        fileName = cleanFileName,
                        slot = slot,
                        disableVerity = disableVerity,
                        disableVerification = disableVerification
                    )
                } else null
            }

            "erase" -> {
                val partition = if (remainingArgs.isNotEmpty()) remainingArgs[0] else ""
                FlashTask(
                    id = id,
                    type = TaskType.ERASE,
                    rawCommandLine = rawCommandLine,
                    partition = partition
                )
            }

            "wipe-super" -> {
                val superFile = if (remainingArgs.isNotEmpty()) extractFileName(remainingArgs[0]) else "super_empty.img"
                FlashTask(
                    id = id,
                    type = TaskType.FLASH,
                    rawCommandLine = rawCommandLine,
                    partition = "super",
                    fileName = superFile
                )
            }

            "-w" -> {
                FlashTask(
                    id = id,
                    type = TaskType.WIPE,
                    rawCommandLine = rawCommandLine
                )
            }

            "reboot" -> {
                val target = if (remainingArgs.isNotEmpty()) remainingArgs[0].lowercase() else ""
                when (target) {
                    "edl" -> FlashTask(id, TaskType.RAW, rawCommandLine, partition = "reboot-edl")
                    "fastboot", "fastbootd" -> FlashTask(
                        id = id,
                        type = TaskType.REBOOT_FASTBOOT,
                        rawCommandLine = rawCommandLine
                    )
                    "bootloader" -> FlashTask(
                        id = id,
                        type = TaskType.REBOOT_BOOTLOADER,
                        rawCommandLine = rawCommandLine
                    )
                    "recovery" -> FlashTask(
                        id = id,
                        type = TaskType.REBOOT_RECOVERY,
                        rawCommandLine = rawCommandLine
                    )
                    else -> FlashTask(
                        id = id,
                        type = TaskType.REBOOT,
                        rawCommandLine = rawCommandLine
                    )
                }
            }

            "reboot-fastboot" -> FlashTask(
                id = id,
                type = TaskType.REBOOT_FASTBOOT,
                rawCommandLine = rawCommandLine
            )

            "reboot-bootloader" -> FlashTask(
                id = id,
                type = TaskType.REBOOT_BOOTLOADER,
                rawCommandLine = rawCommandLine
            )

            "reboot-recovery" -> FlashTask(
                id = id,
                type = TaskType.REBOOT_RECOVERY,
                rawCommandLine = rawCommandLine
            )

            "set_active", "--set-active" -> {
                val targetSlot = if (remainingArgs.isNotEmpty()) remainingArgs[0] else slot ?: "a"
                FlashTask(
                    id = id,
                    type = TaskType.SET_ACTIVE,
                    rawCommandLine = rawCommandLine,
                    slot = targetSlot
                )
            }

            "delete-logical-partition" -> {
                val partition = if (remainingArgs.isNotEmpty()) remainingArgs[0] else ""
                FlashTask(
                    id = id,
                    type = TaskType.DELETE_LOGICAL,
                    rawCommandLine = rawCommandLine,
                    partition = partition
                )
            }

            "create-logical-partition" -> {
                val partition = if (remainingArgs.isNotEmpty()) remainingArgs[0] else ""
                val size = if (remainingArgs.size > 1) remainingArgs[1] else ""
                FlashTask(
                    id = id,
                    type = TaskType.CREATE_LOGICAL,
                    rawCommandLine = rawCommandLine,
                    partition = partition,
                    extraArgs = listOf(size)
                )
            }

            "resize-logical-partition" -> {
                val partition = if (remainingArgs.isNotEmpty()) remainingArgs[0] else ""
                val size = if (remainingArgs.size > 1) remainingArgs[1] else ""
                FlashTask(
                    id = id,
                    type = TaskType.RESIZE_LOGICAL,
                    rawCommandLine = rawCommandLine,
                    partition = partition,
                    extraArgs = listOf(size)
                )
            }

            "snapshot-update" -> FlashTask(
                id = id,
                type = TaskType.RAW,
                rawCommandLine = rawCommandLine,
                partition = "snapshot-update",
                extraArgs = remainingArgs.toList()
            )

            "oem", "flashing", "format", "reboot-edl" -> FlashTask(
                id = id,
                type = TaskType.RAW,
                rawCommandLine = rawCommandLine,
                partition = verb,
                extraArgs = remainingArgs.toList()
            )

            else -> null
        }
    }

    private fun classifyPhases(tasks: List<FlashTask>) {
        val rebootIndex = tasks.indexOfFirst { it.type == TaskType.REBOOT_FASTBOOT }

        for (i in tasks.indices) {
            val t = tasks[i]
            when {
                t.type == TaskType.REBOOT_FASTBOOT -> {
                    t.phase = FlashingPhase.FASTBOOTD_TRANSITION
                }
                t.type == TaskType.REBOOT ||
                (t.type == TaskType.REBOOT_BOOTLOADER && i == tasks.lastIndex) ||
                t.type == TaskType.WIPE ||
                (t.type == TaskType.ERASE && (t.partition.contains("userdata") || t.partition.contains("metadata"))) -> {
                    t.phase = FlashingPhase.FINALIZATION
                }
                t.type in setOf(TaskType.DELETE_LOGICAL, TaskType.CREATE_LOGICAL, TaskType.RESIZE_LOGICAL, TaskType.SET_ACTIVE) -> {
                    t.phase = FlashingPhase.LOGICAL_DYNAMIC
                }
                t.type == TaskType.FLASH -> {
                    if (rebootIndex >= 0) {
                        t.phase = if (i < rebootIndex) FlashingPhase.FIRMWARE_BOOTLOADER else FlashingPhase.LOGICAL_DYNAMIC
                    } else {
                        t.phase = if (isKnownLogicalName(t.partition)) FlashingPhase.LOGICAL_DYNAMIC else FlashingPhase.FIRMWARE_BOOTLOADER
                    }
                }
                else -> {
                    t.phase = if (rebootIndex in 0..i) FlashingPhase.LOGICAL_DYNAMIC else FlashingPhase.FIRMWARE_BOOTLOADER
                }
            }
        }
    }

    fun analyzeScript(tasks: List<FlashTask>, fileMap: Map<String, *>): ScriptAnalysis {
        val firmware = mutableListOf<FlashTask>()
        var rebootTask: FlashTask? = null
        val logical = mutableListOf<FlashTask>()
        val final = mutableListOf<FlashTask>()

        var totalPartitions = 0
        var presentCount = 0

        val lowerKeys = HashSet<String>(fileMap.size * 2)
        for (k in fileMap.keys) {
            lowerKeys.add(k.lowercase())
        }

        for (task in tasks) {
            if (task.type == TaskType.FLASH) {
                totalPartitions++
                val cleanPart = task.partition.lowercase().removeSuffix("_a").removeSuffix("_b")
                val fileLow = task.fileName.lowercase()
                val partLow = task.partition.lowercase()
                val cleanFile = fileLow.removeSuffix(".img").removeSuffix(".bin").removeSuffix(".raw")
                val exists = fileMap.containsKey(task.fileName) ||
                        lowerKeys.contains(fileLow) ||
                        lowerKeys.contains(cleanFile) ||
                        fileMap.containsKey(task.partition) ||
                        lowerKeys.contains(partLow) ||
                        lowerKeys.contains(cleanPart) ||
                        lowerKeys.contains("${cleanPart}.img") ||
                        lowerKeys.contains("${cleanPart}_a.img") ||
                        lowerKeys.contains("${cleanPart}_b.img") ||
                        (fileLow.isNotEmpty() && (
                            lowerKeys.contains("${partLow}.img") ||
                            lowerKeys.contains("${cleanPart}.bin") ||
                            lowerKeys.contains("${cleanPart}.raw") ||
                            lowerKeys.any { it.startsWith(cleanPart) }
                        ))
                task.isFilePresent = exists
                if (exists) presentCount++
            }

            when (task.phase) {
                FlashingPhase.FIRMWARE_BOOTLOADER -> firmware.add(task)
                FlashingPhase.FASTBOOTD_TRANSITION -> rebootTask = task
                FlashingPhase.LOGICAL_DYNAMIC -> logical.add(task)
                FlashingPhase.FINALIZATION -> final.add(task)
            }
        }

        return ScriptAnalysis(
            tasks = tasks,
            firmwareTasks = firmware,
            rebootTransitionTask = rebootTask,
            logicalTasks = logical,
            finalTasks = final,
            totalPartitionsCount = totalPartitions,
            presentPartitionsCount = presentCount,
            uniquePartitionsCount = countUniquePartitions(tasks)
        )
    }

    private fun extractFileName(pathToken: String): String {
        var clean = pathToken.trim().removeSurrounding("\"").removeSurrounding("'")
        clean = clean.replace("%~dp0", "")
        clean = clean.replace("%CD%\\", "")
        clean = clean.replace("%CD%/", "")
        clean = clean.replace("\\", "/")
        val lastSlash = clean.lastIndexOf('/')
        return if (lastSlash >= 0) {
            clean.substring(lastSlash + 1)
        } else {
            clean
        }
    }

    private fun tokenize(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuote = false
        var quoteChar = ' '

        for (i in line.indices) {
            val c = line[i]
            when {
                (c == '"' || c == '\'') && !inQuote -> {
                    inQuote = true
                    quoteChar = c
                }
                c == quoteChar && inQuote -> {
                    inQuote = false
                }
                c.isWhitespace() && !inQuote -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.clear()
                    }
                }
                else -> {
                    current.append(c)
                }
            }
        }

        if (current.isNotEmpty()) {
            result.add(current.toString())
        }

        return result
    }
}
