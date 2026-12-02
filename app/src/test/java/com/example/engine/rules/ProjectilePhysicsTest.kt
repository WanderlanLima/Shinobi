package com.example.engine.rules

import com.example.engine.ProjectilePhysics
import com.example.engine.Wind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class ProjectilePhysicsTest {

    /** Distância até o tiro voltar à altura de saída. */
    private fun range(angle: Float, power: Float, wind: Wind): Float {
        val s = ProjectilePhysics.launch(0f, 0f, angle, power)
        repeat(ProjectilePhysics.stepsFor(10f)) {
            ProjectilePhysics.step(s, wind)
            if (s.vy > 0f && s.y >= 0f) return s.x
        }
        error("o tiro não voltou")
    }

    @Test
    fun `sem vento o alcance segue a conta de balistica`() {
        val angle = (-PI / 4).toFloat() // 45° para cima (a tela cresce para baixo)
        val v = ProjectilePhysics.launchSpeed(0.6f)
        val expected = v * v / ProjectilePhysics.GRAVITY
        val actual = range(angle, 0.6f, Wind.CALM)
        assertEquals(expected, actual, expected * 0.01f)
    }

    @Test
    fun `vento a favor aumenta o alcance e contra diminui`() {
        val angle = (-PI / 4).toFloat()
        val calm = range(angle, 0.6f, Wind.CALM)
        assertTrue(range(angle, 0.6f, Wind(5f, 0)) > calm)
        assertTrue(range(angle, 0.6f, Wind(5f, 180)) < calm)
    }

    @Test
    fun `a mesma entrada da sempre a mesma trajetoria`() {
        val wind = Wind(3.7f, 210)
        val a = ProjectilePhysics.launch(10f, 20f, -1f, 0.8f)
        val b = ProjectilePhysics.launch(10f, 20f, -1f, 0.8f)
        repeat(500) { ProjectilePhysics.step(a, wind) }
        repeat(500) { ProjectilePhysics.step(b, wind) }
        assertEquals(a.x, b.x, 0f)
        assertEquals(a.y, b.y, 0f)
    }

    @Test
    fun `passos fixos`() {
        assertEquals(1440, ProjectilePhysics.stepsFor(6f))
        assertEquals(12, ProjectilePhysics.stepsFor(0.05f))
    }
}
