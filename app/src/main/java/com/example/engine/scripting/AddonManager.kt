package com.example.engine.scripting

data class BlenderAddon(
    val id: String,
    val name: String,
    val author: String,
    val version: String,
    val category: String,
    val description: String,
    val code: String,
    val enabled: Boolean = false
)

object BuiltinAddons {

    fun defaultAddons(): List<BlenderAddon> = listOf(
        parseAddonMetadata(
            id = "addon_mechanical_gears",
            fallbackName = "Add Mesh: Mechanical Gear",
            code = """
bl_info = {
    "name": "Add Mesh: Mechanical Gear",
    "author": "Studio 3D Community",
    "version": "(1, 2, 0)",
    "category": "Add Mesh",
    "description": "Generates interlocking mechanical bevel gears with bpy."
}

import bpy

class MESH_OT_add_gear_pair(bpy.types.Operator):
    bl_idname = "mesh.add_gear_pair"
    bl_label = "Spawn Meshed Gear Pair"
    bl_description = "Creates two interlocking mechanical gears"

    def execute(self, context):
        bpy.ops.mesh.primitive_gear_add(teeth=12, radius=1.1, thickness=0.38, location=(-1.15, 0.0, 0.0))
        bpy.ops.mesh.primitive_gear_add(teeth=12, radius=1.1, thickness=0.38, location=(1.15, 0.0, 0.0))
        obj = bpy.context.active_object
        obj.rotation_euler = (0.0, 0.26, 0.0)
        print("Spawned interlocking gear pair")

def register():
    bpy.utils.register_class(MESH_OT_add_gear_pair)

def unregister():
    bpy.utils.unregister_class(MESH_OT_add_gear_pair)

register()
""".trimIndent(),
            enabled = true
        ),
        parseAddonMetadata(
            id = "addon_radial_array",
            fallbackName = "Object: Radial Circular Array",
            code = """
bl_info = {
    "name": "Object: Radial Circular Array",
    "author": "Blender Scripts",
    "version": "(1, 0, 4)",
    "category": "Object",
    "description": "Arranges procedural pillars in a 360-degree radial ring."
}

import bpy
import math

class OBJECT_OT_radial_ring(bpy.types.Operator):
    bl_idname = "object.radial_ring"
    bl_label = "Build 8-Pillar Radial Ring"
    bl_description = "Places 8 cylinders evenly along a 3.2m radius circle"

    def execute(self, context):
        count = 8
        radius = 3.2
        for i in range(count):
            angle = (i / count) * 2.0 * math.pi
            x = math.cos(angle) * radius
            z = math.sin(angle) * radius
            bpy.ops.mesh.primitive_cylinder_add(radius=0.25, depth=1.8, location=(x, 0.9, z))
        print(f"Created {count} radial ring pillars")

def register():
    bpy.utils.register_class(OBJECT_OT_radial_ring)

def unregister():
    bpy.utils.unregister_class(OBJECT_OT_radial_ring)

register()
""".trimIndent(),
            enabled = false
        ),
        parseAddonMetadata(
            id = "addon_auto_rig_character",
            fallbackName = "Rigging: Humanoid Auto-Rig",
            code = """
bl_info = {
    "name": "Rigging: Humanoid Auto-Rig",
    "author": "Rigify Mobile",
    "version": "(2, 1, 0)",
    "category": "Rigging",
    "description": "Spawns a stylized mesh + Armature skeleton ready for Pose Mode."
}

import bpy

class RIG_OT_spawn_rigged_figure(bpy.types.Operator):
    bl_idname = "rig.spawn_figure"
    bl_label = "Spawn Rigged Suzanne + Armature"
    bl_description = "Creates a subdivided Suzanne head with a humanoid armature"

    def execute(self, context):
        bpy.ops.mesh.primitive_monkey_add(location=(0.0, 0.6, 0.0))
        bpy.ops.object.shade_smooth()
        bpy.ops.object.armature_add(location=(0.0, 0.0, 0.0))
        print("Spawned rigged mesh & armature")

def register():
    bpy.utils.register_class(RIG_OT_spawn_rigged_figure)

def unregister():
    bpy.utils.unregister_class(RIG_OT_spawn_rigged_figure)

register()
""".trimIndent(),
            enabled = false
        ),
        parseAddonMetadata(
            id = "addon_three_point_light",
            fallbackName = "Lighting: Studio 3-Point Rig",
            code = """
bl_info = {
    "name": "Lighting: Studio 3-Point Rig",
    "author": "RenderLab",
    "version": "(1, 1, 0)",
    "category": "Lighting",
    "description": "Adds Key, Fill, and Rim studio lights around the origin."
}

import bpy

class LIGHT_OT_three_point_studio(bpy.types.Operator):
    bl_idname = "light.three_point_studio"
    bl_label = "Setup 3-Point Studio Lights"
    bl_description = "Places Key, Fill, and Rim lights"

    def execute(self, context):
        bpy.ops.object.light_add(type='POINT', location=(3.5, 4.0, 3.5))
        bpy.context.active_object.name = "KeyLight"
        bpy.ops.object.light_add(type='POINT', location=(-3.8, 2.2, 2.5))
        bpy.context.active_object.name = "FillLight"
        bpy.ops.object.light_add(type='POINT', location=(0.0, 3.5, -4.0))
        bpy.context.active_object.name = "RimLight"
        print("3-Point studio lighting setup complete")

def register():
    bpy.utils.register_class(LIGHT_OT_three_point_studio)

def unregister():
    bpy.utils.unregister_class(LIGHT_OT_three_point_studio)

register()
""".trimIndent(),
            enabled = false
        )
    )

    fun parseAddonMetadata(id: String, code: String, fallbackName: String = "Custom Add-on", enabled: Boolean = true): BlenderAddon {
        fun extractField(key: String, default: String): String {
            val regex = Regex(""""$key"\s*:\s*"([^"]+)"""")
            return regex.find(code)?.groupValues?.get(1) ?: default
        }
        return BlenderAddon(
            id = id,
            name = extractField("name", fallbackName),
            author = extractField("author", "Custom Author"),
            version = extractField("version", "1.0.0"),
            category = extractField("category", "User Script"),
            description = extractField("description", "Custom Blender Python (.py) add-on"),
            code = code,
            enabled = enabled
        )
    }

    val sampleConsoleScript = """
# Studio 3D Python (bpy) Console
import bpy, math

# Spawn a torus & smooth shade it
bpy.ops.mesh.primitive_torus_add(major_radius=1.4, minor_radius=0.3, location=(0.0, 0.8, 0.0))
obj = bpy.context.active_object
obj.name = "HaloTorus"
bpy.ops.object.shade_smooth()
print("Created:", obj.name, "Total objects:", len(bpy.data.objects))
""".trimIndent()
}
