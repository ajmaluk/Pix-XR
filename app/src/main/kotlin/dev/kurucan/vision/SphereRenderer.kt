package dev.kurucan.vision

import android.opengl.GLES30.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-Kotlin UV sphere mesh builder + GL ES 3.0 renderer for real 180-degree hemisphere
 * and 360-degree equirectangular projection (with optional side-by-side stereo UV split).
 */
class SphereRenderer {
    enum class Projection { HALF_180, FULL_360 }

    data class MeshData(
        /** Interleaved x, y, z, u, v (5 floats per vertex). */
        val vertices: FloatArray,
        val indices: ShortArray,
    )

    private var halfVbo = 0
    private var halfIbo = 0
    private var halfCount = 0
    private var fullVbo = 0
    private var fullIbo = 0
    private var fullCount = 0
    private val program2d = runCatching { Program(Shaders.SPHERE_V, Shaders.sphereF(false)) }.getOrNull()
    private val programOes = runCatching { Program(Shaders.SPHERE_V, Shaders.sphereF(true)) }.getOrNull()

    fun draw(
        projection: Projection,
        texId: Int,
        external: Boolean,
        viewProj: FloatArray,
        eyePos: FloatArray,
        radiusM: Float,
        sbsEye: Int, // -1 mono, 0 left half, 1 right half
        alpha: Float = 1f,
    ) {
        if (texId == 0) return
        val prog = if (external) programOes else program2d
        prog ?: return
        ensureUploaded(projection)
        val vbo = if (projection == Projection.HALF_180) halfVbo else fullVbo
        val ibo = if (projection == Projection.HALF_180) halfIbo else fullIbo
        val count = if (projection == Projection.HALF_180) halfCount else fullCount
        if (vbo == 0 || ibo == 0 || count == 0) return

        prog.use()
        glUniformMatrix4fv(prog["uViewProj"], 1, false, viewProj, 0)
        glUniform3f(prog["uCenter"], eyePos[0], eyePos[1], eyePos[2])
        glUniform1f(prog["uRadius"], radiusM)
        glUniform1f(prog["uAlpha"], alpha)
        val uScale = if (sbsEye >= 0) 0.5f else 1f
        val uBias = if (sbsEye == 1) 0.5f else 0f
        glUniform2f(prog["uUvBias"], uBias, 0f)
        glUniform2f(prog["uUvScale"], uScale, 1f)
        Gl.bind(0, texId, if (external) android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GL_TEXTURE_2D)
        glUniform1i(prog["uTex"], 0)

        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo)
        glEnableVertexAttribArray(0)
        glEnableVertexAttribArray(1)
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 20, 0)
        glVertexAttribPointer(1, 2, GL_FLOAT, false, 20, 12)
        glDrawElements(GL_TRIANGLES, count, GL_UNSIGNED_SHORT, 0)
        glDisableVertexAttribArray(1)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun ensureUploaded(projection: Projection) {
        if (projection == Projection.HALF_180 && halfVbo != 0) return
        if (projection == Projection.FULL_360 && fullVbo != 0) return
        val mesh = buildMesh(projection)
        val vbo = Gl.buffer(mesh.vertices)
        val iboIds = IntArray(1)
        glGenBuffers(1, iboIds, 0)
        val ibo = iboIds[0]
        val sb: ShortBuffer = ByteBuffer.allocateDirect(mesh.indices.size * 2)
            .order(ByteOrder.nativeOrder()).asShortBuffer().apply {
                put(mesh.indices)
                position(0)
            }
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo)
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 2, sb, GL_STATIC_DRAW)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0)
        if (projection == Projection.HALF_180) {
            halfVbo = vbo; halfIbo = ibo; halfCount = mesh.indices.size
        } else {
            fullVbo = vbo; fullIbo = ibo; fullCount = mesh.indices.size
        }
    }

    companion object {
        /** Builds unit-radius inward-facing sphere / hemisphere mesh (viewable from origin looking toward -Z). */
        fun buildMesh(projection: Projection, stacks: Int = 20, slices: Int = 36): MeshData {
            val yawSpan = if (projection == Projection.HALF_180) PI else 2.0 * PI
            val vertCount = (stacks + 1) * (slices + 1)
            val verts = FloatArray(vertCount * 5)
            var v = 0
            for (i in 0..stacks) {
                val t = i.toDouble() / stacks
                val lat = (t - 0.5) * PI // -pi/2 .. +pi/2
                val cosLat = cos(lat)
                val sinLat = sin(lat)
                for (j in 0..slices) {
                    val s = j.toDouble() / slices
                    val yaw = (s - 0.5) * yawSpan
                    // Forward is -Z at yaw=0.
                    val x = (sin(yaw) * cosLat).toFloat()
                    val y = sinLat.toFloat()
                    val z = (-cos(yaw) * cosLat).toFloat()
                    verts[v++] = x
                    verts[v++] = y
                    verts[v++] = z
                    verts[v++] = s.toFloat()
                    verts[v++] = (1.0 - t).toFloat()
                }
            }
            val idx = ShortArray(stacks * slices * 6)
            var k = 0
            val stride = slices + 1
            for (i in 0 until stacks) {
                for (j in 0 until slices) {
                    val a = i * stride + j
                    val b = a + 1
                    val c = a + stride
                    val d = c + 1
                    idx[k++] = a.toShort()
                    idx[k++] = c.toShort()
                    idx[k++] = b.toShort()
                    idx[k++] = b.toShort()
                    idx[k++] = c.toShort()
                    idx[k++] = d.toShort()
                }
            }
            return MeshData(verts, idx)
        }
    }
}
