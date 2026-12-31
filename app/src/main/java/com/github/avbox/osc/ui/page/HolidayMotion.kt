package com.github.avbox.osc.ui.page

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Each flight has an independent birth time, lifetime and route. Compute time from
 * the animation clock so skipped frames don't speed up or slow down the scene.
 */
internal class HolidayMotion(val kind: String, seed: Int = Random.nextInt(), compact: Boolean = false) {
    companion object {
        const val PERIOD_SECONDS = 72
        private const val TAU = (PI * 2).toFloat()
    }

    private class Flight(random: Random, val start: Float, val life: Float) {
        val x = random.nextFloat()
        val y = random.nextFloat()
        val phase = random.nextFloat() * TAU
        val phase2 = random.nextFloat() * TAU
        val frequency = .55f + random.nextFloat() * 1.28f
        val direction = random.nextFloat() * 2f - 1f
        val depth = random.nextFloat()
        val amplitude = .45f + random.nextFloat() * .85f
        val spin = random.nextFloat() * 2f - 1f
    }

    // One reusable pose for the drawing loop. Nothing is allocated per frame.
    class Pose {
        var x = 0f
        var y = 0f
        var size = 0f
        var rotation = 0f
        var width = 1f
        var alpha = 0f
        var progress = 0f
        var sway = 0f
    }

    private val flights: Array<Flight>
    private val rising = kind == "lantern" || kind == "bubbles"

    init {
        // The first number is the number of arrivals over a whole cycle.
        val (total, minLife, maxLife) = when (kind) {
            "snow" -> Triple(224, 7f, 15f)
            "petals" -> Triple(150, 6f, 15f)
            "redpacket" -> Triple(92, 5f, 11f)
            "lantern" -> Triple(55, 10f, 19f)
            "fireflies" -> Triple(137, 8f, 18f)
            "paws" -> Triple(34, 3.7f, 5.3f)
            "meteor" -> Triple(94, .66f, 1.54f)
            else -> Triple(104, 5f, 12f)
        }
        val random = Random(seed)
        val count = if (compact) (total + 1) / 2 else total
        flights = Array(count) { i ->
            val jitter = if (kind == "meteor") 2.3f else 1.1f
            val time = (i + random.nextFloat() * jitter) * PERIOD_SECONDS / count
            Flight(random, time % PERIOD_SECONDS, minLife + random.nextFloat() * (maxLife - minLife))
        }
    }

    val count get() = flights.size

    fun sample(index: Int, seconds: Float, w: Float, h: Float, density: Float, out: Pose): Boolean {
        val flight = flights[index]
        val elapsed = seconds - flight.start
        val age = if (elapsed < 0f) elapsed + PERIOD_SECONDS else elapsed
        if (age >= flight.life) return false
        val t = age / flight.life
        val side = min(w, h)
        val scale = min(density, side / 280f)
        val depth = flight.depth
        val strength = .4f + .53f * depth
        val phase = flight.phase + age * flight.frequency
        val roll = flight.phase2 + age * .73f
        val sway = sin(phase) * .73f + sin(roll) * .27f
        val fade = min(t * 7f, (1f - t) * 4f).coerceIn(0f, 1f)
        out.progress = t
        out.sway = sway
        out.size = scale * (.47f + depth * .64f)
        out.width = 1f
        out.alpha = strength * fade
        out.rotation = 0f
        when (kind) {
            "meteor" -> {
                val angle = .31f + flight.y * .53f
                val distance = side * (.48f + .38f * depth) * (t * .83f + t * t * .17f)
                out.x = w * (.12f + flight.x * .94f) - cos(angle) * distance
                out.y = h * (.014f + .095f * flight.amplitude) + sin(angle) * distance
                out.rotation = 29.43f - angle * 180f / PI.toFloat()
                out.alpha = strength * min(t * 5, (1f - t) * 2.7f).coerceIn(0f, 1f)
            }
            "fireflies" -> {
                // The light pulses on a different clock from the wandering motion.
                out.x = w * (.05f + .9f * flight.x) + side * .09f * flight.amplitude * sway
                out.y = h * (.12f + .39f * flight.y) + side * .046f * (cos(phase * .71f) + .47f * sin(roll * 1.63f))
                out.alpha *= .56f + .44f * sin(flight.phase2 + age * (1.25f + 2.4f * depth))
            }
            "paws" -> {
                // A short trail of alternating left and right steps. Each print stays put.
                out.x = w * (.16f + .68f * flight.x)
                out.y = h * (.29f + .22f * flight.y)
                out.rotation = flight.direction * 56f
                out.alpha = strength
            }
            else -> {
                val lift = when (kind) {
                    "redpacket" -> t * (.58f + .42f * t)
                    "bubbles" -> t * (.79f + .21f * t)
                    else -> t
                }
                val bob = when (kind) {
                    "petals" -> .021f * sin(phase * 1.55f)
                    "lantern" -> .009f * cos(phase * .68f)
                    "bubbles" -> .015f * cos(phase)
                    else -> .006f * sin(roll)
                }
                val travel = .49f + .16f * flight.y
                val height = if (rising) travel * (1f - lift) else travel * lift
                out.y = h * height + side * bob
                val swing = when (kind) {
                    "lantern" -> .036f
                    "petals" -> .099f
                    "snow" -> .065f
                    "redpacket" -> .050f
                    else -> .043f
                }
                // A shared gust, sampled at each flight's position, plus individual drift.
                val gust = sin(seconds * (TAU * 5 / PERIOD_SECONDS) + flight.x * 3f + height * 2f)
                val drift = (t - .5f) * flight.direction * .22f
                out.x = w * (.035f + .93f * flight.x) + side * (swing * (sway * flight.amplitude + gust * .48f) + drift)
                out.rotation = when (kind) {
                    "lantern" -> 8f * sway + 4f * flight.spin
                    "redpacket" -> 24f * sway + 26f * flight.spin
                    "bubbles" -> 9f * sway
                    else -> flight.phase * 57f + 310f * t * flight.spin + 22f * sin(phase)
                }
                if (kind == "petals") out.width = .14f + .86f * abs(cos(phase * .95f + roll))
                if (kind == "bubbles") {
                    out.size *= .76f + .24f * lift
                    out.width = 1f + .056f * sin(phase * 2f)
                }
            }
        }
        if (kind != "paws") out.alpha *= ((.64f - out.y / h) * 14f).coerceIn(0f, 1f)
        return true
    }
}
