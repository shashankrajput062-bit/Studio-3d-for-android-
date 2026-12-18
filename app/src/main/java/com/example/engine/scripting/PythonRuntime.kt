package com.example.engine.scripting

import com.example.engine.math.Vec3
import com.example.engine.model.*
import java.util.UUID
import kotlin.math.*

interface BpySceneBridge {
    fun getObjects(): List<SceneObject>
    fun getActiveObject(): SceneObject?
    fun setActiveObject(id: String?)
    fun addObject(obj: SceneObject)
    fun updateObject(obj: SceneObject)
    fun removeObject(id: String)
    fun registerOperator(op: RegisteredBpyOperator)
    fun unregisterOperator(idName: String)
}

data class RegisteredBpyOperator(
    val idName: String,
    val label: String,
    val description: String,
    val sourceAddonId: String,
    val executeBody: List<String>,
    val scriptEnvGlobals: Map<String, Any?> = emptyMap()
)

data class PythonExecutionResult(
    val success: Boolean,
    val output: List<String>,
    val error: String? = null
)

class PythonRuntime(private val bridge: BpySceneBridge) {

    private class PyFunction(val params: List<String>, val body: List<String>)
    private class PyClass(
        val name: String,
        val blIdName: String,
        val blLabel: String,
        val blDesc: String,
        val executeBody: List<String>
    )

    private val outputLog = ArrayList<String>()
    private val functions = HashMap<String, PyFunction>()
    private val classes = HashMap<String, PyClass>()

    fun execute(
        code: String,
        addonId: String = "console",
        initialGlobals: Map<String, Any?> = emptyMap()
    ): PythonExecutionResult {
        outputLog.clear()
        val env = HashMap<String, Any?>(initialGlobals)
        env["True"] = true
        env["False"] = false
        env["None"] = null
        env["math_pi"] = PI

        return try {
            val lines = preprocessLines(code)
            execBlock(lines, env, addonId)
            PythonExecutionResult(success = true, output = outputLog.toList())
        } catch (e: Throwable) {
            PythonExecutionResult(
                success = false,
                output = outputLog.toList(),
                error = e.message ?: e::class.simpleName
            )
        }
    }

    fun invokeOperator(op: RegisteredBpyOperator): PythonExecutionResult {
        outputLog.clear()
        val env = HashMap<String, Any?>(op.scriptEnvGlobals)
        env["True"] = true; env["False"] = false; env["None"] = null
        return try {
            execBlock(op.executeBody, env, op.sourceAddonId)
            PythonExecutionResult(success = true, output = outputLog.toList())
        } catch (e: Throwable) {
            PythonExecutionResult(success = false, output = outputLog.toList(), error = e.message)
        }
    }

    private fun preprocessLines(code: String): List<String> {
        val raw = code.replace("\r\n", "\n").split("\n")
        val merged = ArrayList<String>()
        var buf = StringBuilder()
        var bracketDepth = 0
        for (line in raw) {
            val stripped = stripComment(line)
            if (stripped.isBlank()) continue
            if (buf.isEmpty()) buf.append(stripped) else buf.append(" ").append(stripped.trim())
            for (ch in stripped) {
                when (ch) {
                    '(', '[', '{' -> bracketDepth++
                    ')', ']', '}' -> bracketDepth = (bracketDepth - 1).coerceAtLeast(0)
                }
            }
            if (bracketDepth == 0) {
                merged.add(buf.toString())
                buf = StringBuilder()
            }
        }
        if (buf.isNotEmpty()) merged.add(buf.toString())
        return merged
    }

    private fun stripComment(line: String): String {
        var inSingle = false
        var inDouble = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '\'' && !inDouble) inSingle = !inSingle
            else if (c == '"' && !inSingle) inDouble = !inDouble
            else if (c == '#' && !inSingle && !inDouble) return line.substring(0, i)
        }
        return line
    }

    private fun indentOf(line: String): Int {
        var count = 0
        for (c in line) {
            if (c == ' ') count++
            else if (c == '\t') count += 4
            else break
        }
        return count
    }

    private fun extractBlock(lines: List<String>, startIdx: Int, parentIndent: Int): Pair<List<String>, Int> {
        val block = ArrayList<String>()
        var i = startIdx
        var blockIndent = -1
        while (i < lines.size) {
            val ind = indentOf(lines[i])
            if (ind <= parentIndent) break
            if (blockIndent == -1) blockIndent = ind
            block.add(lines[i])
            i++
        }
        return block to i
    }

    private fun execBlock(lines: List<String>, env: MutableMap<String, Any?>, addonId: String): Any? {
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val ind = indentOf(raw)
            val stmt = raw.trim()
            if (stmt.isEmpty() || stmt.startsWith("import ") || stmt.startsWith("from ")) {
                i++
                continue
            }
            if (stmt.startsWith("return ")) {
                return evalExpr(stmt.removePrefix("return ").trim(), env, addonId)
            }
            if (stmt == "return" || stmt == "pass") {
                i++
                continue
            }

            // Function definition
            if (stmt.startsWith("def ") && stmt.endsWith(":")) {
                val sig = stmt.removePrefix("def ").removeSuffix(":").trim()
                val fname = sig.substringBefore("(").trim()
                val params = sig.substringAfter("(").substringBeforeLast(")")
                    .split(",").map { it.trim().substringBefore("=").trim() }.filter { it.isNotEmpty() }
                val (body, nextIdx) = extractBlock(lines, i + 1, ind)
                functions[fname] = PyFunction(params, body)
                i = nextIdx
                continue
            }

            // Class definition (supports Blender bpy.types.Operator!)
            if (stmt.startsWith("class ") && stmt.endsWith(":")) {
                val cname = stmt.removePrefix("class ").substringBefore("(").substringBefore(":").trim()
                val (body, nextIdx) = extractBlock(lines, i + 1, ind)
                var blId = "object.${cname.lowercase()}"
                var blLabel = cname
                var blDesc = ""
                var execBody: List<String> = emptyList()
                var bi = 0
                while (bi < body.size) {
                    val bStmt = body[bi].trim()
                    val bInd = indentOf(body[bi])
                    when {
                        bStmt.startsWith("bl_idname") -> blId = evalExpr(bStmt.substringAfter("=").trim(), env, addonId)?.toString() ?: blId
                        bStmt.startsWith("bl_label") -> blLabel = evalExpr(bStmt.substringAfter("=").trim(), env, addonId)?.toString() ?: blLabel
                        bStmt.startsWith("bl_description") -> blDesc = evalExpr(bStmt.substringAfter("=").trim(), env, addonId)?.toString() ?: blDesc
                        bStmt.startsWith("def execute(") -> {
                            val (eb, nbi) = extractBlock(body, bi + 1, bInd)
                            execBody = eb
                            bi = nbi
                            continue
                        }
                    }
                    bi++
                }
                classes[cname] = PyClass(cname, blId, blLabel, blDesc, execBody)
                i = nextIdx
                continue
            }

            // For loop
            if (stmt.startsWith("for ") && stmt.contains(" in ") && stmt.endsWith(":")) {
                val header = stmt.removePrefix("for ").removeSuffix(":").trim()
                val varName = header.substringBefore(" in ").trim()
                val iterExpr = header.substringAfter(" in ").trim()
                val iterable = evalExpr(iterExpr, env, addonId)
                val (body, nextIdx) = extractBlock(lines, i + 1, ind)
                val items: List<Any?> = when (iterable) {
                    is List<*> -> iterable
                    is IntRange -> iterable.toList()
                    else -> emptyList()
                }
                for (item in items) {
                    env[varName] = item
                    execBlock(body, env, addonId)
                }
                i = nextIdx
                continue
            }

            // If / Elif / Else
            if (stmt.startsWith("if ") && stmt.endsWith(":")) {
                val cond = isTruthy(evalExpr(stmt.removePrefix("if ").removeSuffix(":").trim(), env, addonId))
                val (ifBody, afterIf) = extractBlock(lines, i + 1, ind)
                var nextIdx = afterIf
                var executed = false
                if (cond) {
                    execBlock(ifBody, env, addonId)
                    executed = true
                }
                while (nextIdx < lines.size && indentOf(lines[nextIdx]) == ind) {
                    val branch = lines[nextIdx].trim()
                    if (branch.startsWith("elif ") && branch.endsWith(":")) {
                        val (eBody, afterE) = extractBlock(lines, nextIdx + 1, ind)
                        if (!executed && isTruthy(evalExpr(branch.removePrefix("elif ").removeSuffix(":").trim(), env, addonId))) {
                            execBlock(eBody, env, addonId)
                            executed = true
                        }
                        nextIdx = afterE
                    } else if (branch == "else:") {
                        val (eBody, afterE) = extractBlock(lines, nextIdx + 1, ind)
                        if (!executed) execBlock(eBody, env, addonId)
                        nextIdx = afterE
                        break
                    } else break
                }
                i = nextIdx
                continue
            }

            // Compound assignments (+=, -=, *=)
            val augOps = listOf("+=", "-=", "*=", "/=")
            val foundAug = augOps.firstOrNull { stmt.contains(it) && !isInsideQuotes(stmt, stmt.indexOf(it)) }
            if (foundAug != null) {
                val lhs = stmt.substringBefore(foundAug).trim()
                val rhsVal = evalExpr(stmt.substringAfter(foundAug).trim(), env, addonId)
                val curVal = evalExpr(lhs, env, addonId)
                val res = applyBinaryOp(curVal, rhsVal, foundAug.first().toString())
                assignTarget(lhs, res, env)
                i++
                continue
            }

            // Assignment (=)
            val eqIdx = findTopLevelEquals(stmt)
            if (eqIdx > 0) {
                val lhs = stmt.substring(0, eqIdx).trim()
                val rhs = stmt.substring(eqIdx + 1).trim()
                val value = evalExpr(rhs, env, addonId)
                assignTarget(lhs, value, env)
                i++
                continue
            }

            // Expression statement
            evalExpr(stmt, env, addonId)
            i++
        }
        return null
    }

    private fun assignTarget(lhs: String, value: Any?, env: MutableMap<String, Any?>) {
        if (lhs.contains(".")) {
            val objPath = lhs.substringBeforeLast(".")
            val prop = lhs.substringAfterLast(".")
            val target = resolvePropertyTarget(objPath, env)
            if (target is SceneObject) {
                val updated = when (prop) {
                    "name" -> target.copy(name = value?.toString() ?: target.name)
                    "location" -> target.copy(location = toVec3(value, target.location))
                    "rotation_euler" -> target.copy(rotationDeg = toVec3(value, target.rotationDeg) * (180f / PI.toFloat()))
                    "scale" -> target.copy(scale = toVec3(value, target.scale))
                    "hide_viewport" -> target.copy(visible = !(value as? Boolean ?: false))
                    else -> target
                }
                bridge.updateObject(updated)
                return
            }
        }
        env[lhs] = value
    }

    private fun resolvePropertyTarget(expr: String, env: Map<String, Any?>): Any? {
        if (expr == "bpy.context.active_object" || expr == "bpy.context.object") return bridge.getActiveObject()
        return env[expr]
    }

    private fun evalExpr(rawExpr: String, env: MutableMap<String, Any?>, addonId: String): Any? {
        val expr = rawExpr.trim()
        if (expr.isEmpty()) return null

        // Tuple literal (a, b, c)
        if (expr.startsWith("(") && expr.endsWith(")") && matchingClose(expr, 0) == expr.lastIndex) {
            val inner = expr.substring(1, expr.length - 1)
            val parts = splitTopLevel(inner, ',')
            return if (parts.size > 1) parts.map { evalExpr(it, env, addonId) } else evalExpr(inner, env, addonId)
        }
        // List literal [a, b, c]
        if (expr.startsWith("[") && expr.endsWith("]") && matchingClose(expr, 0) == expr.lastIndex) {
            val inner = expr.substring(1, expr.length - 1).trim()
            if (inner.isEmpty()) return ArrayList<Any?>()
            return splitTopLevel(inner, ',').map { evalExpr(it, env, addonId) }.toMutableList()
        }
        // Dict literal {k: v}
        if (expr.startsWith("{") && expr.endsWith("}") && matchingClose(expr, 0) == expr.lastIndex) {
            val inner = expr.substring(1, expr.length - 1).trim()
            val map = LinkedHashMap<String, Any?>()
            if (inner.isNotEmpty()) {
                splitTopLevel(inner, ',').forEach { pair ->
                    val kv = splitTopLevel(pair, ':')
                    if (kv.size == 2) {
                        val k = evalExpr(kv[0], env, addonId)?.toString() ?: ""
                        val v = evalExpr(kv[1], env, addonId)
                        map[k] = v
                    }
                }
            }
            return map
        }

        // String literals (including f-strings)
        if (expr.startsWith("f\"") && expr.endsWith("\"")) {
            return evalFString(expr.substring(2, expr.length - 1), env, addonId)
        }
        if (expr.startsWith("f'") && expr.endsWith("'")) {
            return evalFString(expr.substring(2, expr.length - 1), env, addonId)
        }
        if ((expr.startsWith("\"") && expr.endsWith("\"")) || (expr.startsWith("'") && expr.endsWith("'"))) {
            return expr.substring(1, expr.length - 1)
        }

        // Comparison operators
        for (op in listOf("==", "!=", ">=", "<=", ">", "<")) {
            val idx = findTopLevelOp(expr, op)
            if (idx > 0) {
                val l = evalExpr(expr.substring(0, idx), env, addonId)
                val r = evalExpr(expr.substring(idx + op.length), env, addonId)
                return compareValues(l, r, op)
            }
        }

        // Binary + / -
        val addIdx = findTopLevelAddSub(expr)
        if (addIdx > 0) {
            val l = evalExpr(expr.substring(0, addIdx), env, addonId)
            val r = evalExpr(expr.substring(addIdx + 1), env, addonId)
            return applyBinaryOp(l, r, expr[addIdx].toString())
        }

        // Binary * / %
        val mulIdx = findTopLevelMulDiv(expr)
        if (mulIdx > 0) {
            val l = evalExpr(expr.substring(0, mulIdx), env, addonId)
            val r = evalExpr(expr.substring(mulIdx + 1), env, addonId)
            return applyBinaryOp(l, r, expr[mulIdx].toString())
        }

        // Unary minus
        if (expr.startsWith("-")) {
            val v = evalExpr(expr.substring(1), env, addonId)
            return if (v is Number) -v.toDouble() else v
        }

        // Number literal
        expr.toDoubleOrNull()?.let { d ->
            return if (!expr.contains('.') && d == floor(d)) d.toInt() else d
        }

        // Function / method calls: foo(...)
        val parenIdx = findTopLevelChar(expr, '(')
        if (parenIdx > 0 && expr.endsWith(")")) {
            val target = expr.substring(0, parenIdx).trim()
            val argsStr = expr.substring(parenIdx + 1, expr.length - 1)
            return evalCall(target, argsStr, env, addonId)
        }

        // Indexing: bpy.data.objects["Cube"]
        val brkIdx = findTopLevelChar(expr, '[')
        if (brkIdx > 0 && expr.endsWith("]")) {
            val target = expr.substring(0, brkIdx).trim()
            val key = evalExpr(expr.substring(brkIdx + 1, expr.length - 1), env, addonId)
            if (target == "bpy.data.objects") {
                return if (key is Number) bridge.getObjects().getOrNull(key.toInt())
                else bridge.getObjects().firstOrNull { it.name == key?.toString() }
            }
            val container = evalExpr(target, env, addonId)
            return when (container) {
                is List<*> -> if (key is Number) container.getOrNull(key.toInt()) else null
                is Map<*, *> -> container[key?.toString()]
                else -> null
            }
        }

        // Variable / bpy property lookup
        if (env.containsKey(expr)) return env[expr]
        return when (expr) {
            "bpy.context.active_object", "bpy.context.object" -> bridge.getActiveObject()
            "bpy.data.objects" -> bridge.getObjects()
            "math.pi" -> PI
            "math.tau" -> 2.0 * PI
            "math.e" -> E
            else -> {
                if (expr.contains(".")) {
                    val base = expr.substringBeforeLast(".")
                    val prop = expr.substringAfterLast(".")
                    val obj = evalExpr(base, env, addonId)
                    if (obj is SceneObject) {
                        return when (prop) {
                            "name" -> obj.name
                            "location" -> listOf(obj.location.x.toDouble(), obj.location.y.toDouble(), obj.location.z.toDouble())
                            "rotation_euler" -> listOf(
                                Math.toRadians(obj.rotationDeg.x.toDouble()),
                                Math.toRadians(obj.rotationDeg.y.toDouble()),
                                Math.toRadians(obj.rotationDeg.z.toDouble())
                            )
                            "scale" -> listOf(obj.scale.x.toDouble(), obj.scale.y.toDouble(), obj.scale.z.toDouble())
                            else -> null
                        }
                    }
                    if (obj is Vec3) {
                        return when (prop) {
                            "x" -> obj.x.toDouble(); "y" -> obj.y.toDouble(); "z" -> obj.z.toDouble(); else -> null
                        }
                    }
                }
                null
            }
        }
    }

    private fun evalCall(target: String, argsStr: String, env: MutableMap<String, Any?>, addonId: String): Any? {
        val posArgs = ArrayList<Any?>()
        val kwArgs = HashMap<String, Any?>()
        if (argsStr.isNotBlank()) {
            for (rawArg in splitTopLevel(argsStr, ',')) {
                val eq = findTopLevelEquals(rawArg)
                if (eq > 0) {
                    val k = rawArg.substring(0, eq).trim()
                    val v = evalExpr(rawArg.substring(eq + 1), env, addonId)
                    kwArgs[k] = v
                } else {
                    posArgs.add(evalExpr(rawArg, env, addonId))
                }
            }
        }

        // Builtins
        when (target) {
            "print" -> {
                outputLog.add(posArgs.joinToString(" ") { formatValue(it) })
                return null
            }
            "range" -> {
                val start = if (posArgs.size >= 2) toInt(posArgs[0]) else 0
                val stop = if (posArgs.size >= 2) toInt(posArgs[1]) else toInt(posArgs.firstOrNull())
                val step = if (posArgs.size >= 3) toInt(posArgs[2]).coerceAtLeast(1) else 1
                return (start until stop step step).toList()
            }
            "len" -> return when (val a = posArgs.firstOrNull()) {
                is Collection<*> -> a.size
                is String -> a.length
                else -> 0
            }
            "int" -> return toInt(posArgs.firstOrNull())
            "float" -> return toDouble(posArgs.firstOrNull())
            "str" -> return formatValue(posArgs.firstOrNull())
            "abs" -> return abs(toDouble(posArgs.firstOrNull()))
            "min" -> return posArgs.map { toDouble(it) }.minOrNull() ?: 0.0
            "max" -> return posArgs.map { toDouble(it) }.maxOrNull() ?: 0.0
            "round" -> return round(toDouble(posArgs.firstOrNull()))
            "Vector" -> {
                val seq = posArgs.firstOrNull() as? List<*>
                return if (seq != null) toVec3(seq, Vec3.ZERO)
                else Vec3(toFloat(posArgs.getOrNull(0)), toFloat(posArgs.getOrNull(1)), toFloat(posArgs.getOrNull(2)))
            }
            "math.sin" -> return sin(toDouble(posArgs.firstOrNull()))
            "math.cos" -> return cos(toDouble(posArgs.firstOrNull()))
            "math.tan" -> return tan(toDouble(posArgs.firstOrNull()))
            "math.sqrt" -> return sqrt(toDouble(posArgs.firstOrNull()).coerceAtLeast(0.0))
            "math.radians" -> return Math.toRadians(toDouble(posArgs.firstOrNull()))
            "math.degrees" -> return Math.toDegrees(toDouble(posArgs.firstOrNull()))
            "bpy.utils.register_class" -> {
                val clsName = argsStr.trim()
                val cls = classes[clsName] ?: error("Class '$clsName' not found.")
                bridge.registerOperator(
                    RegisteredBpyOperator(
                        idName = cls.blIdName,
                        label = cls.blLabel,
                        description = cls.blDesc,
                        sourceAddonId = addonId,
                        executeBody = cls.executeBody,
                        scriptEnvGlobals = env.toMap()
                    )
                )
                outputLog.add("Registered operator: ${cls.blLabel} (${cls.blIdName})")
                return null
            }
            "bpy.utils.unregister_class" -> {
                val clsName = argsStr.trim()
                classes[clsName]?.let { bridge.unregisterOperator(it.blIdName) }
                return null
            }
        }

        // bpy.ops.*
        if (target.startsWith("bpy.ops.")) {
            return execBpyOp(target.removePrefix("bpy.ops."), kwArgs)
        }

        // bpy.data.materials.new(...)
        if (target == "bpy.data.materials.new") {
            val mName = kwArgs["name"]?.toString() ?: posArgs.firstOrNull()?.toString() ?: "PyMaterial"
            return MaterialData(name = mName)
        }

        // User-defined Python functions
        functions[target]?.let { fn ->
            val localEnv = HashMap(env)
            fn.params.forEachIndexed { idx, p ->
                localEnv[p] = kwArgs[p] ?: posArgs.getOrNull(idx)
            }
            return execBlock(fn.body, localEnv, addonId)
        }

        return null
    }

    private fun execBpyOp(op: String, kw: Map<String, Any?>): String? {
        val loc = toVec3(kw["location"], Vec3.ZERO)
        val rot = toVec3(kw["rotation"], Vec3.ZERO) * (180f / PI.toFloat())
        val size = toFloat(kw["size"], 2f)
        val radius = toFloat(kw["radius"], 1f)

        fun spawnMesh(baseName: String, mesh: MeshData): String {
            val count = bridge.getObjects().count { it.name.startsWith(baseName) }
            val name = if (count == 0) baseName else "$baseName.${count.toString().padStart(3, '0')}"
            val obj = SceneObject(
                id = UUID.randomUUID().toString(),
                name = name,
                type = SceneObjectType.MESH,
                location = loc,
                rotationDeg = rot,
                mesh = mesh
            )
            bridge.addObject(obj)
            bridge.setActiveObject(obj.id)
            return "FINISHED"
        }

        return when (op) {
            "mesh.primitive_cube_add" -> spawnMesh("Cube", MeshPrimitives.createCube(size))
            "mesh.primitive_uv_sphere_add" -> spawnMesh("Sphere", MeshPrimitives.createUvSphere(radius))
            "mesh.primitive_ico_sphere_add" -> spawnMesh("Icosphere", MeshPrimitives.createIcosphere(radius, toInt(kw["subdivisions"], 2)))
            "mesh.primitive_cylinder_add" -> spawnMesh("Cylinder", MeshPrimitives.createCylinder(radius, toFloat(kw["depth"], 2f)))
            "mesh.primitive_cone_add" -> spawnMesh("Cone", MeshPrimitives.createCone(toFloat(kw["radius1"], 1f), toFloat(kw["depth"], 2f)))
            "mesh.primitive_plane_add" -> spawnMesh("Plane", MeshPrimitives.createPlane(size))
            "mesh.primitive_torus_add" -> spawnMesh("Torus", MeshPrimitives.createTorus(toFloat(kw["major_radius"], 1f), toFloat(kw["minor_radius"], 0.35f)))
            "mesh.primitive_monkey_add" -> spawnMesh("Suzanne", MeshPrimitives.createSuzanne())
            "mesh.primitive_gear_add" -> spawnMesh("Gear", MeshPrimitives.createGear(toInt(kw["teeth"], 12), radius, toFloat(kw["thickness"], 0.4f)))
            "object.armature_add" -> {
                val obj = SceneObject(
                    id = UUID.randomUUID().toString(),
                    name = "Armature",
                    type = SceneObjectType.ARMATURE,
                    location = loc,
                    bones = MeshPrimitives.createHumanoidRig()
                )
                bridge.addObject(obj)
                bridge.setActiveObject(obj.id)
                "FINISHED"
            }
            "object.light_add" -> {
                val obj = SceneObject(
                    id = UUID.randomUUID().toString(),
                    name = "PointLight",
                    type = SceneObjectType.LIGHT,
                    location = loc
                )
                bridge.addObject(obj)
                bridge.setActiveObject(obj.id)
                "FINISHED"
            }
            "object.duplicate" -> {
                val active = bridge.getActiveObject() ?: return "CANCELLED"
                val copy = active.copy(id = UUID.randomUUID().toString(), name = "${active.name}.001", location = active.location + Vec3(1.5f, 0f, 0f))
                bridge.addObject(copy)
                bridge.setActiveObject(copy.id)
                "FINISHED"
            }
            "object.delete" -> {
                bridge.getActiveObject()?.let { bridge.removeObject(it.id) }
                "FINISHED"
            }
            "object.shade_smooth" -> {
                bridge.getActiveObject()?.let { bridge.updateObject(it.copy(material = it.material.copy(smoothShading = true))) }
                "FINISHED"
            }
            "object.shade_flat" -> {
                bridge.getActiveObject()?.let { bridge.updateObject(it.copy(material = it.material.copy(smoothShading = false))) }
                "FINISHED"
            }
            "object.modifier_add" -> {
                val active = bridge.getActiveObject() ?: return "CANCELLED"
                val mType = when (kw["type"]?.toString()?.uppercase()) {
                    "SUBSURF" -> ModifierType.SUBDIVISION
                    "MIRROR" -> ModifierType.MIRROR
                    "ARRAY" -> ModifierType.ARRAY
                    "SOLIDIFY" -> ModifierType.SOLIDIFY
                    "BEVEL" -> ModifierType.BEVEL
                    else -> ModifierType.SUBDIVISION
                }
                val newMod = SceneModifier(id = UUID.randomUUID().toString(), type = mType)
                bridge.updateObject(active.copy(modifiers = active.modifiers + newMod))
                "FINISHED"
            }
            "transform.translate" -> {
                val active = bridge.getActiveObject() ?: return "CANCELLED"
                val delta = toVec3(kw["value"], Vec3.ZERO)
                bridge.updateObject(active.copy(location = active.location + delta))
                "FINISHED"
            }
            "transform.resize" -> {
                val active = bridge.getActiveObject() ?: return "CANCELLED"
                val s = toVec3(kw["value"], Vec3.ONE)
                bridge.updateObject(active.copy(scale = Vec3(active.scale.x * s.x, active.scale.y * s.y, active.scale.z * s.z)))
                "FINISHED"
            }
            else -> {
                outputLog.add("Executed bpy.ops.$op")
                "FINISHED"
            }
        }
    }

    // --- Helpers ---
    private fun evalFString(template: String, env: MutableMap<String, Any?>, addonId: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < template.length) {
            if (template[i] == '{') {
                val end = template.indexOf('}', i + 1)
                if (end > i) {
                    val inner = template.substring(i + 1, end)
                    sb.append(formatValue(evalExpr(inner, env, addonId)))
                    i = end + 1
                    continue
                }
            }
            sb.append(template[i])
            i++
        }
        return sb.toString()
    }

    private fun formatValue(v: Any?): String = when (v) {
        null -> "None"
        is List<*> -> "(${v.joinToString(", ") { formatValue(it) }})"
        is Vec3 -> "Vector((${v.x}, ${v.y}, ${v.z}))"
        is SceneObject -> "<bpy_struct, Object(\"${v.name}\")>"
        else -> v.toString()
    }

    private fun toInt(v: Any?, default: Int = 0): Int = when (v) {
        is Number -> v.toInt()
        is String -> v.toIntOrNull() ?: default
        else -> default
    }

    private fun toDouble(v: Any?, default: Double = 0.0): Double = when (v) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull() ?: default
        else -> default
    }

    private fun toFloat(v: Any?, default: Float = 0f): Float = toDouble(v, default.toDouble()).toFloat()

    private fun toVec3(v: Any?, fallback: Vec3): Vec3 = when (v) {
        is Vec3 -> v
        is List<*> -> Vec3(
            toFloat(v.getOrNull(0), fallback.x),
            toFloat(v.getOrNull(1), fallback.y),
            toFloat(v.getOrNull(2), fallback.z)
        )
        else -> fallback
    }

    private fun isTruthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotEmpty()
        is Collection<*> -> v.isNotEmpty()
        else -> true
    }

    private fun applyBinaryOp(l: Any?, r: Any?, op: String): Any? {
        if (op == "+" && (l is String || r is String)) return "${formatValue(l)}${formatValue(r)}"
        val ld = toDouble(l); val rd = toDouble(r)
        val res = when (op) {
            "+" -> ld + rd
            "-" -> ld - rd
            "*" -> ld * rd
            "/" -> if (abs(rd) > 1e-9) ld / rd else 0.0
            "%" -> if (abs(rd) > 1e-9) ld % rd else 0.0
            else -> ld
        }
        return if (l is Int && r is Int && op != "/") res.toInt() else res
    }

    private fun compareValues(l: Any?, r: Any?, op: String): Boolean {
        if (l is String || r is String) {
            return when (op) {
                "==" -> l?.toString() == r?.toString()
                "!=" -> l?.toString() != r?.toString()
                else -> false
            }
        }
        val ld = toDouble(l); val rd = toDouble(r)
        return when (op) {
            "==" -> abs(ld - rd) < 1e-6
            "!=" -> abs(ld - rd) >= 1e-6
            ">" -> ld > rd
            "<" -> ld < rd
            ">=" -> ld >= rd
            "<=" -> ld <= rd
            else -> false
        }
    }

    private fun splitTopLevel(text: String, delim: Char): List<String> {
        val out = ArrayList<String>()
        var depth = 0; var inS = false; var inD = false; var start = 0
        for (i in text.indices) {
            val c = text[i]
            if (c == '\'' && !inD) inS = !inS
            else if (c == '"' && !inS) inD = !inD
            else if (!inS && !inD) {
                when (c) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> depth--
                    delim -> if (depth == 0) {
                        out.add(text.substring(start, i).trim())
                        start = i + 1
                    }
                }
            }
        }
        out.add(text.substring(start).trim())
        return out
    }

    private fun findTopLevelEquals(s: String): Int {
        var depth = 0; var inS = false; var inD = false
        for (i in s.indices) {
            val c = s[i]
            if (c == '\'' && !inD) inS = !inS
            else if (c == '"' && !inS) inD = !inD
            else if (!inS && !inD) {
                when (c) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> depth--
                    '=' -> if (depth == 0) {
                        val prev = s.getOrNull(i - 1)
                        val next = s.getOrNull(i + 1)
                        if (prev !in listOf('=', '!', '<', '>', '+', '-', '*', '/') && next != '=') return i
                    }
                }
            }
        }
        return -1
    }

    private fun findTopLevelOp(s: String, op: String): Int {
        var depth = 0; var inS = false; var inD = false
        var i = 0
        while (i <= s.length - op.length) {
            val c = s[i]
            if (c == '\'' && !inD) inS = !inS
            else if (c == '"' && !inS) inD = !inD
            else if (!inS && !inD) {
                when (c) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> depth--
                    else -> if (depth == 0 && s.startsWith(op, i)) return i
                }
            }
            i++
        }
        return -1
    }

    private fun findTopLevelAddSub(s: String): Int {
        var depth = 0; var inS = false; var inD = false
        for (i in s.indices.reversed()) {
            val c = s[i]
            if (c == '\'' && !inD) inS = !inS
            else if (c == '"' && !inS) inD = !inD
            else if (!inS && !inD) {
                when (c) {
                    ')', ']', '}' -> depth++
                    '(', '[', '{' -> depth--
                    '+', '-' -> if (depth == 0 && i > 0 && s[i - 1] !in listOf('e', 'E', '(', ',', '=', '+', '-', '*', '/')) return i
                }
            }
        }
        return -1
    }

    private fun findTopLevelMulDiv(s: String): Int {
        var depth = 0; var inS = false; var inD = false
        for (i in s.indices.reversed()) {
            val c = s[i]
            if (c == '\'' && !inD) inS = !inS
            else if (c == '"' && !inS) inD = !inD
            else if (!inS && !inD) {
                when (c) {
                    ')', ']', '}' -> depth++
                    '(', '[', '{' -> depth--
                    '*', '/', '%' -> if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun findTopLevelChar(s: String, ch: Char): Int {
        var depth = 0; var inS = false; var inD = false
        for (i in s.indices) {
            val c = s[i]
            if (c == '\'' && !inD) inS = !inS
            else if (c == '"' && !inS) inD = !inD
            else if (!inS && !inD) {
                if (c == ch && depth == 0) return i
                when (c) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> depth--
                }
            }
        }
        return -1
    }

    private fun matchingClose(s: String, openIdx: Int): Int {
        val open = s[openIdx]
        val close = when (open) { '(' -> ')'; '[' -> ']'; '{' -> '}'; else -> return -1 }
        var depth = 0; var inS = false; var inD = false
        for (i in openIdx until s.length) {
            val c = s[i]
            if (c == '\'' && !inD) inS = !inS
            else if (c == '"' && !inS) inD = !inD
            else if (!inS && !inD) {
                if (c == open) depth++
                else if (c == close) {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun isInsideQuotes(s: String, idx: Int): Boolean {
        if (idx < 0) return false
        var inS = false; var inD = false
        for (i in 0 until idx) {
            if (s[i] == '\'' && !inD) inS = !inS
            else if (s[i] == '"' && !inS) inD = !inD
        }
        return inS || inD
    }
}
