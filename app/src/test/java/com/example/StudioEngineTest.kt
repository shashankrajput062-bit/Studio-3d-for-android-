package com.example

import com.example.engine.io.ModelExporter
import com.example.engine.io.ModelImporter
import com.example.engine.math.Vec3
import com.example.engine.model.*
import com.example.engine.scripting.BuiltinAddons
import com.example.engine.scripting.BpySceneBridge
import com.example.engine.scripting.PythonRuntime
import com.example.engine.scripting.RegisteredBpyOperator
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StudioEngineTest {

    @Test
    fun `export and reimport OBJ GLTF GLB FBX roundtrip`() {
        val cube = SceneObject(
            id = "cube_1",
            name = "TestCube",
            type = SceneObjectType.MESH,
            mesh = MeshPrimitives.createCube(2f)
        )
        for (fmt in listOf(ExportFormat.OBJ, ExportFormat.GLTF, ExportFormat.GLB, ExportFormat.FBX)) {
            val bytes = ModelExporter.export(fmt, listOf(cube))
            assertTrue("${fmt.name} export empty", bytes.isNotEmpty())
            val imported = ModelImporter.importBytes("test.${fmt.extension}", bytes).getOrThrow()
            assertTrue("${fmt.name} reimport produced no meshes", imported.isNotEmpty())
            val mesh = imported.first().mesh!!
            assertEquals(8, mesh.vertexCount)
            assertEquals(12, mesh.triangleCount)
        }
    }

    @Test
    fun `python bpy runtime executes loop and registers blender addon operator`() {
        val objects = mutableListOf<SceneObject>()
        var activeId: String? = null
        val ops = mutableListOf<RegisteredBpyOperator>()
        val bridge = object : BpySceneBridge {
            override fun getObjects() = objects
            override fun getActiveObject() = objects.firstOrNull { it.id == activeId }
            override fun setActiveObject(id: String?) { activeId = id }
            override fun addObject(obj: SceneObject) { objects.add(obj); activeId = obj.id }
            override fun updateObject(obj: SceneObject) {
                val idx = objects.indexOfFirst { it.id == obj.id }
                if (idx >= 0) objects[idx] = obj
            }
            override fun removeObject(id: String) { objects.removeAll { it.id == id } }
            override fun registerOperator(op: RegisteredBpyOperator) { ops.add(op) }
            override fun unregisterOperator(idName: String) { ops.removeAll { it.idName == idName } }
        }
        val runtime = PythonRuntime(bridge)
        val addon = BuiltinAddons.defaultAddons().first()
        val regRes = runtime.execute(addon.code, addon.id)
        assertTrue("Addon registration failed: ${regRes.error}", regRes.success)
        assertEquals(1, ops.size)

        val opRes = runtime.invokeOperator(ops.first())
        assertTrue("Operator execution failed: ${opRes.error}", opRes.success)
        assertEquals(2, objects.size)
    }

    @Test
    fun `rigging automatic weights and pose skinning deform mesh`() {
        val meshObj = SceneObject(
            id = "m1",
            name = "Cyl",
            type = SceneObjectType.MESH,
            mesh = MeshPrimitives.createCylinder(0.4f, 2.0f, 12)
        )
        val arm = SceneObject(
            id = "a1",
            name = "Armature",
            type = SceneObjectType.ARMATURE,
            bones = MeshPrimitives.createHumanoidRig()
        )
        val boundMesh = MeshOperations.autoBindMeshToArmature(meshObj.mesh!!, meshObj, arm)
        assertEquals(boundMesh.vertexCount * 4, boundMesh.skinWeights.size)

        val posedArm = arm.copy(
            bones = arm.bones.map {
                if (it.id == "bone_spine") it.copy(poseRotationDeg = Vec3(0f, 0f, 35f)) else it
            }
        )
        val deformed = MeshOperations.computeSkinnedMesh(boundMesh, meshObj, posedArm)
        assertFalse(deformed.vertices.contentEquals(boundMesh.vertices))
    }
}
