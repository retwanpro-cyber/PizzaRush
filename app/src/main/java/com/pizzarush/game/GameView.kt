package com.pizzarush.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class GameView(context: Context) : View(context) {

    // ------------------------------------------------------------------ data
    private class LevelConfig(
        val number: Int,
        val goal: Int,          // customers to serve
        val spawnMin: Float,    // seconds between cars
        val spawnMax: Float,
        val maxOrder: Int,      // max pizzas per car
        val price: Int          // money per pizza
    )

    private class Oven(val rect: RectF, val zone: RectF, var unlocked: Boolean) {
        var progress = 0f
        var stock = 0
    }

    private class Pad(
        val rect: RectF,
        val title: String,
        val kind: Int,          // 0 oven speed, 1 capacity, 2 run speed, 3 unlock oven
        val baseCost: Int,
        val maxLevel: Int
    ) {
        var level = 0
        var paid = 0
        var needLeave = false
        fun cost(): Int = (baseCost * (1f + level * 0.75f)).toInt()
    }

    private class Car(var x: Float, val order: Int, val color: Int) {
        var received = 0
        var state = 0           // 0 = queue, 2 = leaving
        var targetX = x
    }

    private class Popup(val x: Float, var y: Float, val text: String, val color: Int) {
        var t = 0f
    }

    // ---------------------------------------------------------------- config
    private val levels = listOf(
        LevelConfig(1, 12, 3.5f, 5.5f, 3, 15)
    )
    private var levelIndex = 0
    private val cfg: LevelConfig get() = levels[levelIndex]

    private val WW = 1000f
    private val WH = 1800f
    private val density = context.resources.displayMetrics.density
    private val ovenMax = 10

    private fun k(v: Long): Int = v.toInt()

    private val carColors = intArrayOf(
        k(0xFFE53935), k(0xFF1E88E5), k(0xFF43A047),
        k(0xFFFB8C00), k(0xFF8E24AA), k(0xFF00ACC1)
    )

    // world rects
    private val counterRect = RectF(520f, 350f, 940f, 430f)
    private val dropZone = RectF(560f, 440f, 900f, 570f)
    private val cashZone = RectF(300f, 440f, 480f, 570f)
    private val carSpots = floatArrayOf(740f, 480f, 220f)

    // paints
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }
    private val path = Path()
    private val tmp = RectF()

    // view transform
    private var sc = 1f
    private var ox = 0f
    private var oy = 0f
    private var hudH = 0f

    // game state
    private val ovens = ArrayList<Oven>()
    private val pads = ArrayList<Pad>()
    private val cars = ArrayList<Car>()
    private val popups = ArrayList<Popup>()
    private var px = 700f
    private var py = 760f
    private var facing = 1f
    private var carried = 0
    private var capacity = 4
    private var moveSpeed = 340f
    private var ovenInterval = 2.8f
    private var wallet = 0
    private var cashPile = 0
    private var earned = 0
    private var served = 0
    private var spawned = 0
    private var spawnTimer = 1f
    private var pickupTimer = 0f
    private var dropTimer = 0f
    private var levelTime = 0f
    private var time = 0f
    private var completed = false
    private var completeTimer = 0f
    private var stars = 3
    private var toast = ""
    private var toastT = 0f

    // input
    private var joyActive = false
    private var joyBaseX = 0f
    private var joyBaseY = 0f
    private var joyKnobX = 0f
    private var joyKnobY = 0f
    private var jx = 0f
    private var jy = 0f
    private val btnNext = RectF()
    private val btnReplay = RectF()
    private var lastNs = 0L

    init {
        resetLevel()
    }

    // ----------------------------------------------------------------- setup
    private fun resetLevel() {
        ovens.clear()
        ovens.add(Oven(RectF(70f, 640f, 290f, 780f), RectF(70f, 790f, 290f, 910f), true))
        ovens.add(Oven(RectF(330f, 640f, 550f, 780f), RectF(330f, 790f, 550f, 910f), false))
        pads.clear()
        pads.add(Pad(RectF(330f, 790f, 550f, 910f), "2nd Oven", 3, 80, 1))
        pads.add(Pad(RectF(70f, 1150f, 330f, 1330f), "Oven Speed", 0, 40, 3))
        pads.add(Pad(RectF(370f, 1150f, 630f, 1330f), "Carry +3", 1, 50, 3))
        pads.add(Pad(RectF(670f, 1150f, 930f, 1330f), "Run Speed", 2, 45, 3))
        cars.clear()
        popups.clear()
        px = 700f
        py = 760f
        facing = 1f
        carried = 0
        capacity = 4
        moveSpeed = 340f
        ovenInterval = 2.8f
        wallet = 0
        cashPile = 0
        earned = 0
        served = 0
        spawned = 0
        spawnTimer = 1f
        pickupTimer = 0f
        dropTimer = 0f
        levelTime = 0f
        completed = false
        completeTimer = 0f
        toast = "Grab pizzas and serve the cars!"
        toastT = 3.5f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        hudH = 80f * density
        val availH = h - hudH
        sc = min(w / WW, availH / WH)
        ox = (w - WW * sc) / 2f
        oy = hudH + (availH - WH * sc) / 2f
    }

    // ---------------------------------------------------------------- update
    private fun update(dt: Float) {
        time += dt
        if (toastT > 0f) toastT -= dt
        val pit = popups.iterator()
        while (pit.hasNext()) {
            val q = pit.next()
            q.t += dt
            q.y -= 70f * dt
            if (q.t > 1.1f) pit.remove()
        }
        if (completed) {
            completeTimer += dt
            updateCars(dt)
            return
        }
        levelTime += dt

        // player movement
        val mx = jx * moveSpeed * dt
        val my = jy * moveSpeed * dt
        if (mx != 0f) {
            val nx = (px + mx).coerceIn(60f, 940f)
            if (!hitsOven(nx, py)) px = nx
            facing = if (mx > 0f) 1f else -1f
        }
        if (my != 0f) {
            val ny = (py + my).coerceIn(470f, 1690f)
            if (!hitsOven(px, ny)) py = ny
        }

        // ovens
        for (o in ovens) {
            if (!o.unlocked) continue
            if (o.stock < ovenMax) {
                o.progress += dt / ovenInterval
                if (o.progress >= 1f) {
                    o.progress = 0f
                    o.stock++
                }
            } else {
                o.progress = 0f
            }
        }

        // pick up pizzas
        pickupTimer -= dt
        if (pickupTimer <= 0f && carried < capacity) {
            for (o in ovens) {
                if (o.unlocked && o.stock > 0 && o.zone.contains(px, py)) {
                    o.stock--
                    carried++
                    pickupTimer = 0.12f
                    break
                }
            }
        }

        // serve the front car
        dropTimer -= dt
        val front = cars.firstOrNull { it.state != 2 }
        if (front != null && abs(front.x - front.targetX) < 3f && front.targetX == carSpots[0] &&
            carried > 0 && dropTimer <= 0f && dropZone.contains(px, py)
        ) {
            carried--
            front.received++
            dropTimer = 0.18f
            if (front.received >= front.order) finishOrder(front)
        }

        // collect cash
        if (cashPile > 0 && cashZone.contains(px, py)) {
            wallet += cashPile
            earned += cashPile
            popups.add(Popup(px, py - 120f, "+$" + cashPile, k(0xFF2E9E3F)))
            cashPile = 0
        }

        // pads (upgrades)
        for (pad in pads) {
            if (pad.level >= pad.maxLevel) continue
            val inside = pad.rect.contains(px, py)
            if (!inside) pad.needLeave = false
            if (inside && !pad.needLeave && wallet > 0) {
                val cost = pad.cost()
                val chunk = max(1, (cost * dt * 1.5f).toInt())
                val take = min(min(chunk, wallet), cost - pad.paid)
                wallet -= take
                pad.paid += take
                if (pad.paid >= cost) {
                    pad.paid = 0
                    pad.level++
                    pad.needLeave = true
                    applyUpgrade(pad)
                }
            }
        }

        // spawn cars
        spawnTimer -= dt
        val active = cars.count { it.state != 2 }
        if (spawnTimer <= 0f && active < 3 && served + active < cfg.goal) {
            val order = if (spawned < 2) 1 else 1 + Random.nextInt(cfg.maxOrder)
            cars.add(Car(-140f, order, carColors[Random.nextInt(carColors.size)]))
            spawned++
            spawnTimer = cfg.spawnMin + Random.nextFloat() * (cfg.spawnMax - cfg.spawnMin)
        }
        updateCars(dt)
    }

    private fun updateCars(dt: Float) {
        var idx = 0
        val cit = cars.iterator()
        while (cit.hasNext()) {
            val car = cit.next()
            if (car.state == 2) {
                car.x += 430f * dt
                if (car.x > WW + 300f) cit.remove()
            } else {
                car.targetX = carSpots[min(idx, carSpots.size - 1)]
                idx++
                val d = car.targetX - car.x
                val step = 330f * dt
                car.x = if (abs(d) <= step) car.targetX else car.x + sign(d) * step
            }
        }
    }

    private fun finishOrder(car: Car) {
        car.state = 2
        served++
        val tip = if (Random.nextInt(3) == 0) cfg.price / 2 else 0
        val pay = car.order * cfg.price + tip
        cashPile += pay
        popups.add(Popup(car.x, 120f, "+$" + pay, k(0xFFFFB300)))
        if (served >= cfg.goal) {
            completed = true
            completeTimer = 0f
            stars = if (levelTime < 130f) 3 else if (levelTime < 200f) 2 else 1
        }
    }

    private fun applyUpgrade(pad: Pad) {
        when (pad.kind) {
            0 -> ovenInterval *= 0.75f
            1 -> capacity += 3
            2 -> moveSpeed += 60f
            3 -> ovens[1].unlocked = true
        }
        toast = "Upgraded: " + pad.title
        toastT = 1.8f
    }

    private fun hitsOven(x: Float, y: Float): Boolean {
        for (o in ovens) {
            val cx = x.coerceIn(o.rect.left, o.rect.right)
            val cy = y.coerceIn(o.rect.top, o.rect.bottom)
            val dx = x - cx
            val dy = y - cy
            if (dx * dx + dy * dy < 28f * 28f) return true
        }
        return false
    }

    private fun goNext() {
        if (levelIndex + 1 < levels.size) {
            levelIndex++
            resetLevel()
        } else {
            toast = "Level " + (levelIndex + 2) + " coming soon!"
            toastT = 2.2f
        }
    }

    private fun hintTarget(): RectF? {
        val front = cars.firstOrNull { it.state != 2 }
        if (carried > 0 && front != null) return dropZone
        if (cashPile > 0) return cashZone
        if (carried < capacity) {
            var best: Oven? = null
            for (o in ovens) {
                if (o.unlocked && (best == null || o.stock > best.stock)) best = o
            }
            return best?.zone
        }
        return null
    }

    // ----------------------------------------------------------------- input
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (completed && completeTimer > 1.4f) {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                if (btnNext.contains(e.x, e.y)) goNext()
                else if (btnReplay.contains(e.x, e.y)) resetLevel()
            }
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                joyActive = true
                joyBaseX = e.x
                joyBaseY = e.y
                joyKnobX = e.x
                joyKnobY = e.y
                jx = 0f
                jy = 0f
            }
            MotionEvent.ACTION_MOVE -> if (joyActive) moveJoy(e.x, e.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                joyActive = false
                jx = 0f
                jy = 0f
            }
        }
        return true
    }

    private fun moveJoy(x: Float, y: Float) {
        val r = 60f * density
        var vx = x - joyBaseX
        var vy = y - joyBaseY
        val len = sqrt(vx * vx + vy * vy)
        if (len > r) {
            val f = (len - r) / len
            joyBaseX += vx * f
            joyBaseY += vy * f
            vx = x - joyBaseX
            vy = y - joyBaseY
        }
        joyKnobX = joyBaseX + vx
        joyKnobY = joyBaseY + vy
        jx = vx / r
        jy = vy / r
        val m = sqrt(jx * jx + jy * jy)
        if (m > 1f) {
            jx /= m
            jy /= m
        }
        if (m < 0.12f) {
            jx = 0f
            jy = 0f
        }
    }

    // ------------------------------------------------------------------ draw
    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        var dt = if (lastNs == 0L) 0.016f else (now - lastNs) / 1_000_000_000f
        lastNs = now
        if (dt > 0.05f) dt = 0.05f
        update(dt)

        canvas.drawColor(k(0xFF7CC66B))
        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(sc, sc)
        drawWorld(canvas)
        canvas.restore()
        drawHud(canvas)
        if (completed && completeTimer > 1.4f) drawComplete(canvas)
        drawToast(canvas)
        postInvalidateOnAnimation()
    }

    // helpers
    private fun rr(c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float, color: Int) {
        p.style = Paint.Style.FILL
        p.color = color
        c.drawRoundRect(l, t, r, b, rad, rad, p)
    }

    private fun circle(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        p.style = Paint.Style.FILL
        p.color = color
        c.drawCircle(x, y, r, p)
    }

    private fun text(
        c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int,
        align: Paint.Align = Paint.Align.CENTER
    ) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size
        p.textAlign = align
        p.typeface = Typeface.DEFAULT_BOLD
        c.drawText(s, x, y, p)
    }

    private fun drawPizza(c: Canvas, x: Float, y: Float, r: Float) {
        circle(c, x, y, r, k(0xFFD9923A))
        circle(c, x, y, r * 0.86f, k(0xFFD6422C))
        circle(c, x, y, r * 0.74f, k(0xFFF7C95A))
        val pep = k(0xFFC0392B)
        circle(c, x - r * 0.3f, y - r * 0.2f, r * 0.2f, pep)
        circle(c, x + r * 0.28f, y - r * 0.1f, r * 0.2f, pep)
        circle(c, x, y + r * 0.3f, r * 0.2f, pep)
    }

    private fun drawTree(c: Canvas, x: Float, y: Float) {
        rr(c, x - 9f, y, x + 9f, y + 50f, 4f, k(0xFF8D5A2B))
        circle(c, x, y - 8f, 42f, k(0xFF3E9B4F))
        circle(c, x - 18f, y + 6f, 26f, k(0xFF4CAF5D))
        circle(c, x + 18f, y + 4f, 28f, k(0xFF45A556))
    }

    private fun drawWorld(c: Canvas) {
        for (tx in floatArrayOf(60f, 250f, 470f, 700f, 930f)) drawTree(c, tx, 40f)

        // road
        p.style = Paint.Style.FILL
        p.color = k(0xFF4A4F57)
        c.drawRect(-3000f, 140f, 4000f, 340f, p)
        p.color = k(0xFF3A3E45)
        c.drawRect(-3000f, 140f, 4000f, 150f, p)
        c.drawRect(-3000f, 330f, 4000f, 340f, p)
        dashP.color = k(0xAAFFFFFF)
        c.drawLine(-500f, 240f, 1500f, 240f, dashP)

        // shop floor
        for (i in 0 until 12) {
            for (j in 0 until 17) {
                p.style = Paint.Style.FILL
                p.color = if ((i + j) % 2 == 0) k(0xFFF5E6C8) else k(0xFFEEDBB3)
                c.drawRect(20f + i * 80f, 352f + j * 80f, 20f + (i + 1) * 80f, 352f + (j + 1) * 80f, p)
            }
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = 12f
        p.color = k(0xFF8D5A2B)
        c.drawRect(20f, 352f, 980f, 1712f, p)

        // awning + counter
        for (i in 0 until 10) {
            p.style = Paint.Style.FILL
            p.color = if (i % 2 == 0) k(0xFFE53935) else k(0xFFFFFFFF)
            c.drawRect(520f + i * 42f, 322f, 520f + (i + 1) * 42f, 350f, p)
        }
        rr(c, counterRect.left, counterRect.top, counterRect.right, counterRect.bottom, 14f, k(0xFF9C5B2E))
        rr(c, counterRect.left, counterRect.top, counterRect.right, counterRect.top + 24f, 14f, k(0xFFC98B4B))
        text(c, "DRIVE-THRU", counterRect.centerX(), 413f, 30f, k(0xFFFFFFFF))

        // drop zone
        rr(c, dropZone.left, dropZone.top, dropZone.right, dropZone.bottom, 18f, k(0x55FFD54F))
        dashP.color = k(0xFFFF9800)
        c.drawRoundRect(dropZone, 18f, 18f, dashP)
        drawPizza(c, dropZone.centerX(), dropZone.centerY(), 36f)

        // cash zone
        rr(c, cashZone.left, cashZone.top, cashZone.right, cashZone.bottom, 18f, k(0x5566BB6A))
        dashP.color = k(0xFF2E9E3F)
        c.drawRoundRect(cashZone, 18f, 18f, dashP)
        if (cashPile <= 0) {
            text(c, "$", cashZone.centerX(), cashZone.centerY() + 22f, 70f, k(0x882E9E3F))
        } else {
            val n = min(10, 1 + cashPile / 10)
            for (i in 0 until n) {
                val by = cashZone.bottom - 34f - i * 8f
                rr(c, cashZone.centerX() - 45f, by - 24f, cashZone.centerX() + 45f, by, 6f, k(0xFF43A047))
                rr(c, cashZone.centerX() - 30f, by - 18f, cashZone.centerX() + 30f, by - 6f, 4f, k(0xFF66BB6A))
            }
            text(c, "$" + cashPile, cashZone.centerX(), cashZone.top + 26f, 30f, k(0xFF1B5E20))
        }

        // ovens, pickup zones
        for (o in ovens) {
            drawOven(c, o)
            if (o.unlocked) {
                rr(c, o.zone.left, o.zone.top, o.zone.right, o.zone.bottom, 18f, k(0x55FFB74D))
                dashP.color = k(0xFFFF9800)
                c.drawRoundRect(o.zone, 18f, 18f, dashP)
                for (i in 0 until o.stock) {
                    val gx = o.zone.left + 32f + (i % 5) * 39f
                    val gy = o.zone.top + 40f + (i / 5) * 46f
                    drawPizza(c, gx, gy, 17f)
                }
            }
        }

        // upgrade pads
        for (pad in pads) drawPad(c, pad)

        // cars
        for (car in cars) drawCar(c, car)

        drawPlayer(c)
        drawHint(c)

        // popups
        for (q in popups) {
            val a = ((1f - q.t / 1.1f).coerceIn(0f, 1f) * 255f).toInt()
            text(c, q.text, q.x, q.y, 44f, (q.color and 0x00FFFFFF) or (a shl 24))
        }
    }

    private fun drawOven(c: Canvas, o: Oven) {
        val r = o.rect
        rr(c, r.left, r.top, r.right, r.bottom, 22f, if (o.unlocked) k(0xFF5B5F6B) else k(0xFF9AA0AB))
        rr(c, r.left + 10f, r.top + 10f, r.right - 10f, r.top + 50f, 14f, if (o.unlocked) k(0xFF7A7F8C) else k(0xFFB0B5BF))
        if (o.unlocked) {
            val glow = if (o.stock < ovenMax) k(0xFFFFA63D) else k(0xFF8A8F99)
            rr(c, r.left + 30f, r.top + 62f, r.right - 30f, r.bottom - 14f, 16f, glow)
            if (o.stock < ovenMax) drawPizza(c, r.centerX(), r.top + 100f, 8f + 22f * o.progress)
            // progress bar
            rr(c, r.left + 20f, r.top - 24f, r.right - 20f, r.top - 8f, 8f, k(0xFF37393F))
            if (o.progress > 0.02f) {
                rr(c, r.left + 20f, r.top - 24f, r.left + 20f + (r.width() - 40f) * o.progress, r.top - 8f, 8f, k(0xFF66BB6A))
            }
        } else {
            rr(c, r.left + 30f, r.top + 62f, r.right - 30f, r.bottom - 14f, 16f, k(0xFF7C818C))
            val cx = r.centerX()
            val cy = r.top + 105f
            p.style = Paint.Style.STROKE
            p.strokeWidth = 8f
            p.color = k(0xFFFFFFFF)
            tmp.set(cx - 16f, cy - 44f, cx + 16f, cy - 8f)
            c.drawArc(tmp, 180f, 180f, false, p)
            rr(c, cx - 24f, cy - 20f, cx + 24f, cy + 20f, 6f, k(0xFFFFFFFF))
        }
    }

    private fun drawPad(c: Canvas, pad: Pad) {
        val r = pad.rect
        if (pad.level >= pad.maxLevel) {
            if (pad.kind == 3) return
            rr(c, r.left, r.top, r.right, r.bottom, 20f, k(0x66FFFFFF))
            text(c, pad.title, r.centerX(), r.top + 56f, 30f, k(0xFF6D6D6D))
            text(c, "MAX", r.centerX(), r.centerY() + 24f, 54f, k(0xFF43A047))
            return
        }
        val cost = pad.cost()
        rr(c, r.left, r.top, r.right, r.bottom, 20f, k(0xCCFFFFFF))
        val frac = pad.paid.toFloat() / cost
        if (frac > 0f) {
            p.style = Paint.Style.FILL
            p.color = k(0x8844C767)
            val h = r.height() - 8f
            c.drawRect(r.left + 4f, r.bottom - 4f - h * frac, r.right - 4f, r.bottom - 4f, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = 6f
        p.color = k(0xFF1E88E5)
        c.drawRoundRect(r, 20f, 20f, p)
        text(c, pad.title, r.centerX(), r.top + 44f, 30f, k(0xFF37474F))
        text(c, "$" + (cost - pad.paid), r.centerX(), r.centerY() + 24f, 58f, k(0xFFEF6C00))
        if (pad.maxLevel > 1) {
            for (i in 0 until pad.maxLevel) {
                val dx = r.centerX() + (i - (pad.maxLevel - 1) / 2f) * 34f
                circle(c, dx, r.bottom - 24f, 10f, if (i < pad.level) k(0xFF43A047) else k(0xFFB0BEC5))
            }
        }
    }

    private fun drawCar(c: Canvas, car: Car) {
        val x = car.x
        val y = 240f
        p.style = Paint.Style.FILL
        p.color = k(0x33000000)
        c.drawOval(x - 105f, y + 50f, x + 105f, y + 72f, p)
        rr(c, x - 58f, y - 74f, x + 46f, y - 20f, 20f, car.color)
        rr(c, x - 46f, y - 64f, x + 34f, y - 24f, 12f, k(0xFFBFE6FF))
        circle(c, x - 6f, y - 44f, 13f, k(0xFFFFCF9E))
        rr(c, x - 100f, y - 38f, x + 100f, y + 40f, 24f, car.color)
        rr(c, x - 100f, y + 14f, x + 100f, y + 40f, 12f, k(0x22000000))
        circle(c, x + 90f, y - 6f, 9f, k(0xFFFFF176))
        circle(c, x - 90f, y - 6f, 8f, k(0xFFFFEB3B))
        for (wx in floatArrayOf(x - 58f, x + 58f)) {
            circle(c, wx, y + 42f, 22f, k(0xFF2B2B2B))
            circle(c, wx, y + 42f, 9f, k(0xFFBDBDBD))
        }
        val remain = car.order - car.received
        if (car.state != 2 && remain > 0) {
            rr(c, x - 52f, 62f, x + 52f, 124f, 20f, k(0xFFFFFFFF))
            path.reset()
            path.moveTo(x - 10f, 124f)
            path.lineTo(x + 10f, 124f)
            path.lineTo(x, 138f)
            path.close()
            p.style = Paint.Style.FILL
            p.color = k(0xFFFFFFFF)
            c.drawPath(path, p)
            drawPizza(c, x - 20f, 93f, 20f)
            text(c, "x" + remain, x + 22f, 106f, 36f, k(0xFF3E2723))
        }
    }

    private fun drawPlayer(c: Canvas) {
        val x = px
        val y = py
        p.style = Paint.Style.FILL
        p.color = k(0x33000000)
        c.drawOval(x - 30f, y + 6f, x + 30f, y + 26f, p)
        val pants = k(0xFF2B3A67)
        rr(c, x - 20f, y - 4f, x - 4f, y + 20f, 6f, pants)
        rr(c, x + 4f, y - 4f, x + 20f, y + 20f, 6f, pants)
        rr(c, x - 26f, y - 46f, x + 26f, y + 4f, 16f, k(0xFF3D7BEA))
        rr(c, x - 14f, y - 30f, x + 14f, y + 4f, 8f, k(0xFFFFFFFF))
        circle(c, x, y - 62f, 22f, k(0xFFFFCF9E))
        // cap
        p.style = Paint.Style.FILL
        p.color = k(0xFFE53935)
        tmp.set(x - 24f, y - 88f, x + 24f, y - 40f)
        c.drawArc(tmp, 180f, 180f, true, p)
        val bl = if (facing > 0f) x + 2f else x - 32f
        rr(c, bl, y - 68f, bl + 30f, y - 60f, 4f, k(0xFFC62828))
        val ex = x + facing * 8f
        circle(c, ex - 5f, y - 56f, 2.8f, k(0xFF3E2723))
        circle(c, ex + 7f, y - 56f, 2.8f, k(0xFF3E2723))
        // carried pizza boxes
        for (i in 0 until carried) {
            val bottom = y - 92f - i * 15f
            rr(c, x - 30f, bottom - 14f, x + 30f, bottom, 5f, if (i % 2 == 0) k(0xFFF1E4C8) else k(0xFFE3CDA0))
            rr(c, x - 30f, bottom - 14f, x + 30f, bottom - 10f, 3f, k(0xFFE53935))
        }
        if (carried >= capacity) {
            text(c, "MAX", x, y - 92f - carried * 15f - 10f, 30f, k(0xFFFF6A00))
        }
    }

    private fun drawHint(c: Canvas) {
        if (served >= 4 || completed) return
        val t = hintTarget() ?: return
        val bx = t.centerX()
        val by = t.top - 26f - abs(sin(time * 5f)) * 18f
        path.reset()
        path.moveTo(bx - 24f, by - 38f)
        path.lineTo(bx + 24f, by - 38f)
        path.lineTo(bx, by)
        path.close()
        p.style = Paint.Style.FILL
        p.color = k(0xFFFF9800)
        c.drawPath(path, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 5f
        p.color = k(0xFFFFFFFF)
        c.drawPath(path, p)
    }

    // ------------------------------------------------------------------- hud
    private fun drawHud(c: Canvas) {
        val d = density
        val top = 30f * d
        val w = width.toFloat()

        // wallet
        rr(c, 14f * d, top, 14f * d + 150f * d, top + 44f * d, 22f * d, k(0xAA000000))
        circle(c, 14f * d + 24f * d, top + 22f * d, 15f * d, k(0xFFFFC107))
        text(c, "$", 14f * d + 24f * d, top + 29f * d, 20f * d, k(0xFF7A5200))
        text(c, wallet.toString(), 14f * d + 48f * d, top + 31f * d, 22f * d, k(0xFFFFFFFF), Paint.Align.LEFT)

        // goal
        val gl = w - 14f * d - 190f * d
        rr(c, gl, top, w - 14f * d, top + 44f * d, 22f * d, k(0xAA000000))
        text(
            c, "Level " + cfg.number + "   " + served + "/" + cfg.goal + " served",
            gl + 16f * d, top + 19f * d, 13f * d, k(0xFFFFFFFF), Paint.Align.LEFT
        )
        val bl = gl + 16f * d
        val br = w - 14f * d - 16f * d
        rr(c, bl, top + 26f * d, br, top + 36f * d, 5f * d, k(0xFF424242))
        val f = (served.toFloat() / cfg.goal).coerceIn(0f, 1f)
        if (f > 0f) rr(c, bl, top + 26f * d, bl + (br - bl) * f, top + 36f * d, 5f * d, k(0xFF66BB6A))

        // joystick
        if (joyActive && !completed) {
            circle(c, joyBaseX, joyBaseY, 60f * d, k(0x33FFFFFF))
            p.style = Paint.Style.STROKE
            p.strokeWidth = 3f * d
            p.color = k(0x88FFFFFF)
            c.drawCircle(joyBaseX, joyBaseY, 60f * d, p)
            circle(c, joyKnobX, joyKnobY, 26f * d, k(0x99FFFFFF))
        }
    }

    private fun drawToast(c: Canvas) {
        if (toastT <= 0f || toast.isEmpty()) return
        val d = density
        p.textSize = 16f * d
        p.typeface = Typeface.DEFAULT_BOLD
        val tw = p.measureText(toast)
        val cx = width / 2f
        val cy = height * 0.86f
        rr(c, cx - tw / 2f - 18f * d, cy - 22f * d, cx + tw / 2f + 18f * d, cy + 14f * d, 18f * d, k(0xCC000000))
        text(c, toast, cx, cy, 16f * d, k(0xFFFFFFFF))
    }

    private fun drawStar(c: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        path.reset()
        for (i in 0 until 10) {
            val ang = -PI / 2 + i * PI / 5
            val rad = if (i % 2 == 0) r else r * 0.45f
            val x = cx + (cos(ang) * rad).toFloat()
            val y = cy + (sin(ang) * rad).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        p.style = Paint.Style.FILL
        p.color = color
        c.drawPath(path, p)
    }

    private fun drawComplete(c: Canvas) {
        val d = density
        c.drawColor(k(0xAA000000))
        val pw = min(width * 0.86f, 420f * d)
        val ph = 350f * d
        val l = (width - pw) / 2f
        val t = (height - ph) / 2f
        rr(c, l, t, l + pw, t + ph, 28f * d, k(0xFFFFF8E7))
        text(c, "LEVEL " + cfg.number + " COMPLETE!", width / 2f, t + 56f * d, 26f * d, k(0xFFD2541B))
        for (i in 0 until 3) {
            drawStar(c, width / 2f + (i - 1) * 74f * d, t + 122f * d, 30f * d, if (i < stars) k(0xFFFFC107) else k(0xFFCFC6B4))
        }
        val m = levelTime.toInt() / 60
        val s = levelTime.toInt() % 60
        text(
            c, "Time " + String.format(Locale.US, "%d:%02d", m, s) + "     Earned $" + earned,
            width / 2f, t + 196f * d, 16f * d, k(0xFF5A4A3A)
        )
        btnNext.set(l + 28f * d, t + 222f * d, l + pw - 28f * d, t + 274f * d)
        btnReplay.set(l + 28f * d, t + 286f * d, l + pw - 28f * d, t + 330f * d)
        rr(c, btnNext.left, btnNext.top, btnNext.right, btnNext.bottom, 26f * d, k(0xFF43A047))
        text(c, "NEXT LEVEL", btnNext.centerX(), btnNext.centerY() + 8f * d, 22f * d, k(0xFFFFFFFF))
        rr(c, btnReplay.left, btnReplay.top, btnReplay.right, btnReplay.bottom, 22f * d, k(0xFFFF9800))
        text(c, "REPLAY", btnReplay.centerX(), btnReplay.centerY() + 7f * d, 18f * d, k(0xFFFFFFFF))
    }
}
