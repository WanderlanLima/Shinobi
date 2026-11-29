package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.example.engine.ActiveEffectInstance
import com.example.engine.EffectRenderer
import com.example.engine.NinjaLoader
import com.example.engine.ShinobiAudioEngine
import com.example.engine.ShinobiBattleEngine
import com.example.engine.SpriteAnimator
import com.example.engine.TeamPicker
import com.example.importer.NinjaStorage
import com.example.model.ActionChoice
import com.example.model.AnimRoleKey
import com.example.model.BattleUiSnapshot
import com.example.model.ChaseState
import com.example.model.GameMode
import com.example.model.StatusEffectKind
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                // cada recorte de partícula precisa apontar para uma textura carregada
                rt.legacySpineEffects.forEach { (id, sp) ->
                    assertTrue("$id has regions without a texture page", sp.rg.values.all { it.p in sp.pages.indices })
                }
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
    fun `impact particles and chase strikes stay aligned with Spine impact reach on struck target`() = runBlocking {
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

            // Team 0: Sasuke (idx 0, attack causes POPUP; chase1=Susanoo fist, chase2=Amaterasu) + Kakashi (idx 1, chase1 requires POPUP)
            // Team 1: Naruto (idx 2) + Sakura (idx 3)
            val engine = ShinobiBattleEngine(
                context = context,
                audioEngine = audio,
                teams = listOf(sasuke, kakashi) to listOf(naruto, sakura),
                mode = GameMode.LOCAL,
                onUiUpdate = {},
            )

            // Verify forward reach distances match actual Spine FX reach rather than collapsing to 60f
            val sasukeChase1Reach = engine.debugStrikeStopDistance(0, AnimRoleKey.CHASE, "chase1")
            val sasukeChase2Reach = engine.debugStrikeStopDistance(0, AnimRoleKey.CHASE, "chase2")
            val sasukeUltReach = engine.debugStrikeStopDistance(0, AnimRoleKey.ULTIMATE, "UniqueSkill")
            val narutoChase1Reach = engine.debugStrikeStopDistance(2, AnimRoleKey.CHASE, "chase1")
            val narutoUltReach = engine.debugStrikeStopDistance(2, AnimRoleKey.ULTIMATE, "UniqueSkill")
            val sakuraChase1Reach = engine.debugStrikeStopDistance(3, AnimRoleKey.CHASE, "chase1")
            val kakashiChase1Reach = engine.debugStrikeStopDistance(1, AnimRoleKey.CHASE, "chase1")
            val kakashiUltReach = engine.debugStrikeStopDistance(1, AnimRoleKey.ULTIMATE, "UniqueSkill")

            assertTrue("Sasuke chase1 (Susanoo fist) reach should be ~206f, got $sasukeChase1Reach", sasukeChase1Reach in 190f..222f)
            assertTrue("Sasuke chase2 reach should be ~154f, got $sasukeChase2Reach", sasukeChase2Reach in 138f..170f)
            assertTrue("Sasuke UniqueSkill reach should be ~286f, got $sasukeUltReach", sasukeUltReach in 270f..302f)
            assertTrue("Naruto chase1 reach should be ~178f, got $narutoChase1Reach", narutoChase1Reach in 162f..194f)
            assertTrue("Naruto UniqueSkill reach should be ~250f, got $narutoUltReach", narutoUltReach in 234f..266f)
            assertTrue("Sakura chase1 reach should be ~134f, got $sakuraChase1Reach", sakuraChase1Reach in 118f..150f)
            assertTrue("Kakashi chase1 reach should be ~62f, got $kakashiChase1Reach", kakashiChase1Reach in 54f..78f)
            assertTrue("Kakashi UniqueSkill (Kamui) reach should be ~194f, got $kakashiUltReach", kakashiUltReach in 178f..210f)

            // Trigger Sasuke (0) attacking Naruto (2)
            engine.launchDirectStrikeForTest(attackerIdx = 0, targetIdx = 2, actionChoice = ActionChoice.ATTACK)

            var sawTargetSlashAnchoredOnNaruto = false
            var sawBeamNearNaruto = false
            var sawSasukeChaseAligned = false
            var sawChaseBeamNearNaruto = false
            val phaseTrace = mutableListOf<String>()
            var chaseWaitCtx = ""

            // Step in 16ms increments up to 9 seconds covering STRIKE + full chase chain
            for (step in 0 until 560) {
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
                        abs(eff.worldX - narutoPos.first) < 24f,
                    )
                    sawTargetSlashAnchoredOnNaruto = true
                }

                val beams = engine.debugBeamPositions()
                if (beams.isNotEmpty()) {
                    val b = beams.last()
                    if (dashPhase == "STRIKE" || (dashPhase == "CHASE_WAIT" && comboCount == 1)) {
                        assertTrue(
                            "Impact beam (${b.first}) should spawn at target (${narutoPos.first}), not attacker (${sasukePos.first})",
                            abs(b.first - narutoPos.first) < 28f && abs(b.first - narutoPos.first) < abs(b.first - sasukePos.first),
                        )
                        sawBeamNearNaruto = true
                    } else if (dashPhase == "CHASE_STRIKE" || (dashPhase == "CHASE_WAIT" && comboCount >= 2)) {
                        assertTrue(
                            "Chase beam (${b.first}) should spawn at target (${narutoPos.first})",
                            abs(b.first - narutoPos.first) < 28f,
                        )
                        sawChaseBeamNearNaruto = true
                    }
                }

                if (dashPhase == "CHASE_STRIKE") {
                    val sAnim = engine.debugFighterAnimSlug(0)
                    val kAnim = engine.debugFighterAnimSlug(1)
                    if (sAnim == "chase1" || sAnim == "chase2") {
                        val expectedDist = if (sAnim == "chase1") sasukeChase1Reach else sasukeChase2Reach
                        assertEquals(
                            "Sasuke $sAnim must stop at Spine impact reach ($expectedDist), not behind target",
                            expectedDist,
                            abs(sasukePos.first - narutoPos.first),
                            8f,
                        )
                        assertTrue(
                            "Sasuke Y (${sasukePos.second}) strayed too far from target Y (${narutoPos.second})",
                            abs(sasukePos.second - narutoPos.second) <= 180f,
                        )
                        sawSasukeChaseAligned = true
                    } else if (kAnim == "chase1") {
                        assertEquals(
                            "Kakashi chase1 must stop at Spine reach ($kakashiChase1Reach)",
                            kakashiChase1Reach,
                            abs(kakashiPos.first - narutoPos.first),
                            8f,
                        )
                    }
                }
                if (dashPhase == "NONE") break
            }

            assertTrue("Expected target-anchored slash effect on Naruto during Sasuke attack (trace=$phaseTrace)", sawTargetSlashAnchoredOnNaruto)
            assertTrue("Expected impact SlashBeam at Naruto (trace=$phaseTrace)", sawBeamNearNaruto)
            assertTrue(
                "Expected Sasuke chase strike aligned with Susanoo reach (trace=$phaseTrace, ctx=$chaseWaitCtx)",
                sawSasukeChaseAligned,
            )
            assertTrue("Expected chase SlashBeam at Naruto (trace=$phaseTrace)", sawChaseBeamNearNaruto)

            engine.dispose()
            listOf(naruto, sasuke, kakashi, sakura).forEach { it.dispose() }
        } finally {
            audio.release()
        }
    }

    @Test
    fun `ultimate cut-in videos play mid-animation and resume directly into explosion without 2_6s truncation`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audio = ShinobiAudioEngine(context)
        val storage = NinjaStorage(context)
        val loader = NinjaLoader(context, storage, audio)

        try {
            val (roster, _) = loader.loadFullRoster()
            val naruto = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100304" })
            val sasuke = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100306" })

            // Test Naruto UniqueSkill: jump/airborne -> vdfno_MINGRENjlm.mp4 at 1125ms -> throw/explosion (5000ms & 6450ms)
            val narutoEngine = ShinobiBattleEngine(
                context = context,
                audioEngine = audio,
                teams = listOf(naruto) to listOf(sasuke),
                mode = GameMode.LOCAL,
                onUiUpdate = {},
            )
            narutoEngine.launchDirectStrikeForTest(attackerIdx = 0, targetIdx = 1, actionChoice = ActionChoice.ULTIMATE)

            // APPROACH phase must complete BEFORE cut-in opens
            var sawApproachWithoutVideo = false
            var sawPreVideoUniqueSkill = false
            var triggeredVideoAtElapsed = -1L
            for (step in 0 until 150) {
                narutoEngine.stepSimulationForTest(0.016f)
                val (phase, _) = narutoEngine.debugDashState()
                val (active, showVideo, ref) = narutoEngine.debugCutInState()
                if (phase == "APPROACH") {
                    assertFalse("Cut-in must not trigger before APPROACH completes", active)
                    sawApproachWithoutVideo = true
                }
                if (phase == "STRIKE" && !active) {
                    sawPreVideoUniqueSkill = true
                }
                if (active) {
                    assertTrue("Mid-timeline cut-in should show video immediately", showVideo)
                    assertTrue("Expected Naruto MP4, got $ref", ref?.contains("vdfno_MINGRENjlm") == true)
                    triggeredVideoAtElapsed = narutoEngine.debugFighterAnimElapsedMs(0)
                    break
                }
            }
            assertTrue("Expected APPROACH phase before video", sawApproachWithoutVideo)
            assertTrue("Expected pre-video airborne animation before video", sawPreVideoUniqueSkill)
            assertTrue("Expected Naruto video near 1125ms, got $triggeredVideoAtElapsed", triggeredVideoAtElapsed in 1120L..1200L)

            // Simulation clock must stay frozen while cut-in video is playing
            val frozenElapsed = narutoEngine.debugFighterAnimElapsedMs(0)
            narutoEngine.stepSimulationForTest(0.5f)
            assertEquals("Timeline must remain paused while cut-in plays", frozenElapsed, narutoEngine.debugFighterAnimElapsedMs(0))

            // Finishing the video fast-forwards over baked hover hold frames straight into the throw & explosion
            narutoEngine.finishCutInVideo()
            val resumedElapsed = narutoEngine.debugFighterAnimElapsedMs(0)
            assertTrue("Resumed elapsed ($resumedElapsed) should jump near throw (~4680ms)", resumedElapsed in 4550L..4850L)
            assertEquals("Target should still be undamaged before post-video throw explosion", 0, narutoEngine.debugFighterStats(0).second)

            // Continue simulation through 5000ms and 6450ms Bijuu Rasen-Shuriken explosions
            for (step in 0 until 250) {
                narutoEngine.stepSimulationForTest(0.016f)
                val (phase, _) = narutoEngine.debugDashState()
                if (phase == "CHASE_WAIT" || phase == "RETURN" || phase == "NONE") break
            }
            assertTrue("Post-video Bijuu Rasen-Shuriken damage should land after 5000ms/6450ms", narutoEngine.debugFighterStats(0).second > 0)
            narutoEngine.dispose()

            // Test Sasuke UniqueSkill: ground windup -> vdfno_ZUOZHU_xznh.mp4 at 792ms -> Susanoo slash & explosion (5400ms & 5900ms)
            val sasukeEngine = ShinobiBattleEngine(
                context = context,
                audioEngine = audio,
                teams = listOf(sasuke) to listOf(naruto),
                mode = GameMode.LOCAL,
                onUiUpdate = {},
            )
            sasukeEngine.launchDirectStrikeForTest(attackerIdx = 0, targetIdx = 1, actionChoice = ActionChoice.ULTIMATE)

            var sasukeVideoElapsed = -1L
            for (step in 0 until 120) {
                sasukeEngine.stepSimulationForTest(0.016f)
                val (active, showVideo, ref) = sasukeEngine.debugCutInState()
                if (active) {
                    assertTrue(showVideo)
                    assertTrue("Expected Sasuke MP4, got $ref", ref?.contains("vdfno_ZUOZHU_xznh") == true)
                    sasukeVideoElapsed = sasukeEngine.debugFighterAnimElapsedMs(0)
                    break
                }
            }
            assertTrue("Expected Sasuke video near 792ms, got $sasukeVideoElapsed", sasukeVideoElapsed in 785L..860L)
            sasukeEngine.finishCutInVideo()
            val sasukeResumed = sasukeEngine.debugFighterAnimElapsedMs(0)
            assertTrue("Sasuke resumed elapsed ($sasukeResumed) should jump near 5080ms", sasukeResumed in 4950L..5250L)

            for (step in 0 until 200) {
                sasukeEngine.stepSimulationForTest(0.016f)
                val (phase, _) = sasukeEngine.debugDashState()
                if (phase == "CHASE_WAIT" || phase == "RETURN" || phase == "NONE") break
            }
            assertTrue("Sasuke post-video blast damage should land at 5400ms/5900ms", sasukeEngine.debugFighterStats(0).second > 0)
            sasukeEngine.dispose()

            listOf(naruto, sasuke).forEach { it.dispose() }
        } finally {
            audio.release()
        }
    }

    @Test
    fun `screen overlay effects kkxtips and quanping center cleanly and fill viewport`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audio = ShinobiAudioEngine(context)
        val storage = NinjaStorage(context)
        val loader = NinjaLoader(context, storage, audio)

        try {
            val (roster, _) = loader.loadFullRoster()
            val kakashi = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100361" })
            val naruto = loader.loadNinjaForBattle(roster.first { it.id == "vdfno_100304" })

            val kkxtipsSpine = kakashi.legacySpineEffects["noe_KKXsw"]!!
            val kkxtipsBounds = EffectRenderer.computeScreenEffectBounds(kkxtipsSpine, "kkxtips")!!
            val kkxtipsEff = ActiveEffectInstance(
                id = 1,
                kind = "legacy-spine",
                layer = "front",
                anchorMode = "screen",
                worldX = 0f,
                worldY = 0f,
                dir = 1,
                nativeFacing = "right",
                charWorldScale = 1f,
                startMs = 0L,
                durationMs = 1167L,
                spineData = kkxtipsSpine,
                spineAnimName = "kkxtips",
            )
            val (kDrawX, kDrawY, kScale) = EffectRenderer.computeScreenEffectDrawTransform(kkxtipsEff, 1920, 1080)
            val kRenderedCenterX = kDrawX + kkxtipsBounds.centerX * kScale
            val kRenderedCenterY = kDrawY + kkxtipsBounds.centerCanvasY * kScale
            val kRenderedW = kkxtipsBounds.width * kScale
            assertEquals("kkxtips must be horizontally centered at 960px", 960f, kRenderedCenterX, 2f)
            assertEquals("kkxtips must be vertically centered at 540px", 540f, kRenderedCenterY, 2f)
            assertTrue("kkxtips width ($kRenderedW) should cover most of 1920px viewport", kRenderedW >= 1400f)

            val quanpingSpine = naruto.legacySpineEffects["noe_MRJLMcmnwsy"]!!
            val quanpingBounds = EffectRenderer.computeScreenEffectBounds(quanpingSpine, "quanping")!!
            val quanpingEff = ActiveEffectInstance(
                id = 2,
                kind = "legacy-spine",
                layer = "front",
                anchorMode = "screen",
                worldX = 0f,
                worldY = 0f,
                dir = 1,
                nativeFacing = "right",
                charWorldScale = 1f,
                startMs = 0L,
                durationMs = 200L,
                spineData = quanpingSpine,
                spineAnimName = "quanping",
            )
            val (qDrawX, qDrawY, qScale) = EffectRenderer.computeScreenEffectDrawTransform(quanpingEff, 1920, 1080)
            val qRenderedCenterX = qDrawX + quanpingBounds.centerX * qScale
            val qRenderedCenterY = qDrawY + quanpingBounds.centerCanvasY * qScale
            val qRenderedW = quanpingBounds.width * qScale
            assertEquals("quanping must be horizontally centered at 960px", 960f, qRenderedCenterX, 2f)
            assertEquals("quanping must be vertically centered at 540px", 540f, qRenderedCenterY, 2f)
            assertTrue("quanping width ($qRenderedW) should span viewport", qRenderedW >= 1600f)

            // Verify Kakashi UniqueSkill spawns kkxtips and plays past 2.6s to its 3.5s climax
            val engine = ShinobiBattleEngine(
                context = context,
                audioEngine = audio,
                teams = listOf(kakashi) to listOf(naruto),
                mode = GameMode.LOCAL,
                onUiUpdate = {},
            )
            engine.launchDirectStrikeForTest(attackerIdx = 0, targetIdx = 1, actionChoice = ActionChoice.ULTIMATE)
            var sawKkxtips = false
            var maxStrikeElapsedMs = 0L
            for (step in 0 until 320) {
                engine.stepSimulationForTest(0.016f)
                val (phase, _) = engine.debugDashState()
                if (phase == "STRIKE") {
                    maxStrikeElapsedMs = maxOf(maxStrikeElapsedMs, engine.debugFighterAnimElapsedMs(0))
                }
                if (engine.debugActiveEffects().any { it.spineAnimName == "kkxtips" && it.anchorMode == "screen" }) {
                    sawKkxtips = true
                }
                if (phase == "CHASE_WAIT" || phase == "RETURN" || phase == "NONE") break
            }
            assertTrue("Expected Kakashi Kamui screen effect kkxtips", sawKkxtips)
            assertTrue("Kakashi Kamui must not truncate at 2600ms (saw $maxStrikeElapsedMs)", maxStrikeElapsedMs > 3600L)
            engine.dispose()

            listOf(kakashi, naruto).forEach { it.dispose() }
        } finally {
            audio.release()
        }
    }
}
