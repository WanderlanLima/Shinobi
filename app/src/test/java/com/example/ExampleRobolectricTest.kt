package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.example.engine.NinjaLoader
import com.example.engine.ShinobiAudioEngine
import com.example.engine.ShinobiBattleEngine
import com.example.engine.SpriteAnimator
import com.example.engine.TeamPicker
import com.example.importer.NinjaStorage
import com.example.model.ActionChoice
import com.example.model.BattleUiSnapshot
import com.example.model.ChaseState
import com.example.model.GameMode
import com.example.model.StatusEffectKind
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Shinobi Artillery`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Shinobi Artillery", appName)
    }

    @Test
    fun `spriteAnimator parses impactMs and cameraHeadroomPx`() {
        val json = JSONObject(
            """
            {
              "frames": {
                "jump_0": {
                  "frame": {"x": 0, "y": 0, "w": 120, "h": 140},
                  "sourceSize": {"w": 120, "h": 140},
                  "spriteSourceSize": {"x": 0, "y": 0, "w": 120, "h": 140}
                }
              },
              "meta": {
                "fps": 24,
                "durationMs": 500,
                "impactMs": [140, 320],
                "anchor": {
                  "x": 0.5,
                  "y": 0.9,
                  "cameraHeadroomPx": 280
                }
              }
            }
            """.trimIndent()
        )
        val compiled = SpriteAnimator.parseSpritesheetJson(json, "jump", "anims")
        assertEquals(listOf(140, 320), compiled.impactMs)
        assertEquals(280f, compiled.anchor.cameraHeadroomPx ?: 0f, 0.01f)
    }

    @Test
    fun `all 4 bundled ninjas, combat kits, twoColor spine, and battle engine load cleanly`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audio = ShinobiAudioEngine(context)
        val storage = NinjaStorage(context)
        val loader = NinjaLoader(context, storage, audio)

        try {
            val (roster, detectedUrl) = loader.loadFullRoster()
            assertEquals("./assets", detectedUrl)
            assertTrue("Expected 4 bundled ninjas, got ${roster.size}", roster.size >= 4)
            assertTrue(roster.any { it.id == "vdfno_100304" })
            assertTrue(roster.any { it.id == "vdfno_100306" })
            assertTrue(roster.any { it.id == "vdfno_100311" })
            assertTrue(roster.any { it.id == "vdfno_100361" })

            val aiSquad = TeamPicker.pickAiTeam(roster, 3)
            assertEquals(3, aiSquad.size)
            assertEquals(3, aiSquad.map { it.id }.distinct().size)

            val naruto = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100304" })
            val sasuke = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100306" })
            val sakura = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100311" })
            val kakashi = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100361" })

            val allRuntimes = listOf(naruto, sasuke, sakura, kakashi)
            allRuntimes.forEach { rt ->
                assertTrue("${rt.entry.name} animations missing", rt.animations.size >= 18)
                assertTrue("${rt.entry.name} spine effects missing", rt.legacySpineEffects.isNotEmpty() || rt.effects.isNotEmpty())
                assertTrue("${rt.entry.name} preview face missing", rt.entry.previewFaceRef != null)
                assertTrue("${rt.entry.name} preview art missing", rt.entry.previewArtRef != null)
                assertTrue("${rt.entry.name} preview ico missing", rt.entry.previewIcoRef != null)
            }

            assertTrue(naruto.videoRefs.isNotEmpty())
            assertTrue(sasuke.videoRefs.isNotEmpty())

            // Verify Sakura combat kit (heal ultimate + fall chase)
            assertTrue(sakura.entry.combat.ultimate.statusEffects.any { it.kind == StatusEffectKind.HEAL })
            assertTrue(sakura.entry.combat.chasers.any { ChaseState.FALL in it.requiresStates })

            // Verify Kakashi combat kit (Kamui causes FALL + chase1 causes PARALYSIS)
            assertEquals(ChaseState.FALL, kakashi.entry.combat.ultimate.causesState)
            assertTrue(kakashi.entry.combat.chasers.any { c -> c.statusEffects.any { it.kind == StatusEffectKind.PARALYSIS } })

            // Verify particle anchorMode enrichment from animacoes_instrucoes.json
            val sasukeAtkParticles = sasuke.animations["attack"]?.eventsMs?.particles.orEmpty()
            assertEquals("attacker", sasukeAtkParticles.firstOrNull { it.spineId == "noe_ZUOZHU1" }?.anchorMode)
            assertEquals("target", sasukeAtkParticles.firstOrNull { it.spineId == "noe_zbz_daog1" }?.anchorMode)

            val kakashiUltParticles = kakashi.animations[kakashi.roles.ultimate]?.eventsMs?.particles.orEmpty()
            assertEquals("screen", kakashiUltParticles.firstOrNull { it.effectAnim == "kkxtips" }?.anchorMode)

            val narutoChaseParticles = naruto.animations["chase1"]?.eventsMs?.particles.orEmpty()
            assertEquals("screen", narutoChaseParticles.firstOrNull { it.effectAnim == "quanping" }?.anchorMode)

            // Sasuke manifest has referenceHeightPx = 153 -> charWorldScale = 82 / 153
            val sasukeIdle = sasuke.animations[sasuke.roles.idle ?: "idle"]
            val idleScale = sasukeIdle?.anchor?.worldToPixelScale ?: 1f
            val expectedScale = NinjaLoader.TARGET_BATTLE_BODY_H / (153f / idleScale)
            assertEquals(expectedScale, sasuke.charWorldScale, 0.02f)

            // Verify twoColor timeline keyframes are parsed on Sasuke's legacy Spine FX
            val hasTwoColor = sasuke.legacySpineEffects.values.any { sp ->
                sp.anims.values.any { anim ->
                    anim.slots.values.any { tl -> tl.twoColorLight.isNotEmpty() }
                }
            }
            assertTrue("Expected twoColorLight timeline on Sasuke Spine FX", hasTwoColor)

            var latestSnapshot: BattleUiSnapshot? = null
            val engine = ShinobiBattleEngine(
                context = context,
                audioEngine = audio,
                teams = listOf(naruto, sakura) to listOf(sasuke, kakashi),
                mode = GameMode.IA,
                onUiUpdate = { latestSnapshot = it },
            )
            assertNotNull(latestSnapshot)
            assertEquals(4, latestSnapshot!!.fighters.size)

            val frameBmp = Bitmap.createBitmap(800, 450, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frameBmp)
            engine.stepAndRender(canvas, 800, 450, 1f)
            frameBmp.recycle()

            engine.dispose()
            allRuntimes.forEach { it.dispose() }
        } finally {
            audio.release()
        }
    }

    @Test
    fun `impact particles and chase strikes stay anchored to struck target`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audio = ShinobiAudioEngine(context)
        val storage = NinjaStorage(context)
        val loader = NinjaLoader(context, storage, audio)

        try {
            val (roster, _) = loader.loadFullRoster()
            val naruto = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100304" })
            val sasuke = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100306" })
            val kakashi = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100361" })
            val sakura = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100311" })

            // Team 0: Sasuke (idx 0, attack causes POPUP) + Kakashi (idx 1, chase1 requires POPUP)
            // Team 1: Naruto (idx 2) + Sakura (idx 3)
            val engine = ShinobiBattleEngine(
                context = context,
                audioEngine = audio,
                teams = listOf(sasuke, kakashi) to listOf(naruto, sakura),
                mode = GameMode.LOCAL,
                onUiUpdate = {},
            )

            // Trigger Sasuke (0) attacking Naruto (2)
            engine.launchDirectStrikeForTest(attackerIdx = 0, targetIdx = 2, actionChoice = ActionChoice.ATTACK)

            var sawTargetSlashAnchoredOnNaruto = false
            var sawBeamNearNaruto = false
            var sawChaseStrikeAligned = false
            var sawChaseBeamNearNaruto = false
            val phaseTrace = mutableListOf<String>()
            var chaseWaitCtx = ""

            // Step in 16ms increments up to 6 seconds covering STRIKE -> CHASE_WAIT -> CHASE_DASH -> CHASE_STRIKE
            for (step in 0 until 375) {
                engine.stepSimulationForTest(0.016f)
                val (dashPhase, comboCount) = engine.debugDashState()
                val traceTag = "$dashPhase:$comboCount"
                if (phaseTrace.lastOrNull() != traceTag) phaseTrace.add(traceTag)
                if (dashPhase == "CHASE_WAIT" && chaseWaitCtx.isEmpty()) {
                    chaseWaitCtx = engine.debugChaserContext()
                }
                val sasukePos = engine.debugFighterPos(0)
                val kakashiPos = engine.debugFighterPos(1)
                val narutoPos = engine.debugFighterPos(2)

                val targetSlashEffects = engine.debugActiveEffects().filter {
                    it.spineAnimName == "diyi" && it.anchorMode == "target"
                }
                if (targetSlashEffects.isNotEmpty()) {
                    val eff = targetSlashEffects.first()
                    assertEquals("Target slash effect must follow Naruto (idx 2)", 2, eff.fighterIndex)
                    assertTrue(
                        "Target slash spawned too far from Naruto (${eff.worldX} vs ${narutoPos.first})",
                        abs(eff.worldX - narutoPos.first) < 8f,
                    )
                    sawTargetSlashAnchoredOnNaruto = true
                }

                val beams = engine.debugBeamPositions()
                if (beams.isNotEmpty()) {
                    val b = beams.last()
                    if (dashPhase == "STRIKE" || (dashPhase == "CHASE_WAIT" && comboCount == 1)) {
                        assertTrue(
                            "Impact beam (${b.first}) should spawn at target (${narutoPos.first}), not attacker (${sasukePos.first})",
                            abs(b.first - narutoPos.first) < 10f,
                        )
                        sawBeamNearNaruto = true
                    } else if (dashPhase == "CHASE_STRIKE" || (dashPhase == "CHASE_WAIT" && comboCount >= 2)) {
                        assertTrue(
                            "Chase beam (${b.first}) should spawn at target (${narutoPos.first})",
                            abs(b.first - narutoPos.first) < 12f,
                        )
                        sawChaseBeamNearNaruto = true
                    }
                }

                if (dashPhase == "CHASE_STRIKE") {
                    val activeChaserPos = if (comboCount >= 2 && abs(kakashiPos.first - narutoPos.first) < abs(sasukePos.first - narutoPos.first)) {
                        kakashiPos
                    } else {
                        sasukePos
                    }
                    // Verify attacker intercepted target both horizontally and vertically (including airborne target)
                    assertTrue(
                        "Chaser X (${activeChaserPos.first}) drifted too far from target X (${narutoPos.first})",
                        abs(activeChaserPos.first - narutoPos.first) <= 135f,
                    )
                    assertTrue(
                        "Chaser Y (${activeChaserPos.second}) missed airborne target Y (${narutoPos.second})",
                        abs(activeChaserPos.second - narutoPos.second) <= 45f,
                    )
                    sawChaseStrikeAligned = true
                }
                if (dashPhase == "NONE") break
            }

            assertTrue("Expected target-anchored slash effect on Naruto during Sasuke attack (trace=$phaseTrace)", sawTargetSlashAnchoredOnNaruto)
            assertTrue("Expected impact SlashBeam at Naruto (trace=$phaseTrace)", sawBeamNearNaruto)
            assertTrue(
                "Expected chaser to intercept Naruto closely during CHASE_STRIKE (trace=$phaseTrace, ctx=$chaseWaitCtx)",
                sawChaseStrikeAligned,
            )
            assertTrue("Expected chase SlashBeam at Naruto (trace=$phaseTrace)", sawChaseBeamNearNaruto)

            engine.dispose()
            listOf(naruto, sasuke, kakashi, sakura).forEach { it.dispose() }
        } finally {
            audio.release()
        }
    }
}
