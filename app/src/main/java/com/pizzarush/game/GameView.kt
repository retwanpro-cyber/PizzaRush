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
        val name: String,
        val goal: Int,
        val spawnMin: Float,
        val spawnMax: Float,
        val maxOrder: Int,
        val price: Int,
        val toppedChance: Float,
        val floorA: Int,
        val floorB: Int,
        val grass: Int,
        val idlePerMin: Int
    )

    private class Oven(val rect: RectF, val zone: RectF, var unlocked: Boolean) {
        var progress = 0f
        var stock = 0
    }

    private class Station(val rect: RectF, val inZone: RectF, val outZone: RectF) {
        var unlocked = false
        var queue = 0
        var progress = 0f
        var stock = 0
    }

    // kind: 0 oven speed, 1 capacity, 2 run speed, 3 2nd oven, 4 topping station,
    //       5 recipe, 6 hire chef, 7 hire cashier, 8 train staff, 9 topping speed
    private class Pad(
        val rect: RectF,
        val title: String,
        val kind: Int,
        val baseCost: Int,
        val maxLevel: Int
    ) {
        var level = 0
        var paid = 0
        var needLeave = false
        fun cost(): Int = (baseCost * (1f + level * 0.75f)).toInt()
    }

    private class Car(var x: Float, val needPlain: Int, val needTop: Int, val color: Int) {
        var recvPlain = 0
        var recvTop = 0
        var state = 0           // 0 = queue, 2 = leaving
        var targetX = x
    }

    private class Staff(val isChef: Boolean, var x: Float, var y: Float) {
        var facing = 1f
        var state = 0
        var route = FloatArray(0)
        var idx = 0
        var cargo = 0
        var timer = 0f
        var ovenIdx = 0
    }

    private class Popup(val x: Float, var y: Float, val text: String, val color: Int) {
        var t = 0f
    }

    // ---------------------------------------------------------------- config
    private val levels = listOf(
        LevelConfig(1, "Downtown Slice", 12, 3.5f, 5.5f, 3, 15, 0.25f,
            k(0xFFF5E6C8), k(0xFFEEDBB3), k(0xFF7CC66B), 24),
        LevelConfig(2, "Beach Pizzeria", 20, 3.0f, 4.8f, 4, 18, 0.35f,
            k(0xFFFFF3D6), k(0xFFFFE2A8), k(0xFFF2D49B), 54),
        LevelConfig(3, "Mall Plaza", 30, 2.6f, 4.2f, 5, 22, 0.40f,
            k(0xFFE3EAF2), k(0xFFD2DCE8), k(0xFF8FBF86), 110)
    )
    private var levelIndex = 0
    private val cfg: LevelConfig get() = levels[levelIndex]

    private val perkNames = arrayOf("Head Start", "Hot Ovens", "Premium Cheese")
    private val perkDescs = arrayOf(
        "Start each level with +\$40 cash",
        "Ovens bake 8% faster",
        "Pizzas sell for 8% more"
    )

    private val WW = 1000f
    private val WH = 1800f
    private val density = context.resources.displayMetrics.density
    private val ovenMax = 10
    private val stationMax = 8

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
    private val station = Station(
        RectF(620f, 640f, 940f, 780f),
        RectF(620f, 790f, 770f, 910f),
        RectF(790f, 790f, 940f, 910f)
    )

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

    // persistent progress
    private val prefs = context.getSharedPreferences("pizzarush", Context.MODE_PRIVATE)
    private var bank = 0
    private var unlocked = 1
    private val bestStars = IntArray(3)
    private val staffSaved = IntArray(3)
    private val perks = IntArray(3)
    private var lastCollect = System.currentTimeMillis()

    // screens: 0 = menu, 1 = playing
    private var screen = 0

    // level state
    private val ovens = ArrayList<Oven>()
    private val pads = ArrayList<Pad>()
    private val cars = ArrayList<Car>()
    private val staffList = ArrayList<Staff>()
    private val popups = ArrayList<Popup>()
    private var px = 585f
    private var py = 950f
    private var facing = 1f
    private var carriedPlain = 0
    private var carriedTop = 0
    private var capacity = 4
    private var moveSpeed = 340f
    private var ovenInterval = 2.8f
    private var stationInterval = 2.0f
    private var recipeLevel = 0
    private var staffSkill = 0
    private var wallet = 0
    private var cashPile = 0
    private var earned = 0
    private var served = 0
    private var spawned = 0
    private var spawnTimer = 1f
    private var pickupTimer = 0f
    private var dropTimer = 0f
    private var stationTimer = 0f
    private var levelTime = 0f
    private var completed = false
    private var completeTimer = 0f
    private var stars = 3
    private var lastReward = 0

    private var time = 0f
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
    private var menuDown = false
    private val menuBtn = RectF()
    private val btnNext = RectF()
    private val btnReplay = RectF()
    private val btnMenu = RectF()
    private val levelRects = Array(3) { RectF() }
    private val perkRects = Array(3) { RectF() }
    private val collectRect = RectF()
    private var lastNs = 0L

    init {
        loadSave()
        resetLevel()
        val pend = pendingIdle()
        if (pend >= 1) {
            toast = "Welcome back! $" + pend + " ready to collect"
            toastT = 3.5f
        }
    }

    // ------------------------------------------------------------ save / idle
    private fun loadSave() {
        bank = prefs.getInt("bank", 0)
        unlocked = prefs.getInt("unlocked", 1)
        lastCollect = prefs.getLong("last", System.currentTimeMillis())
        for (i in 0 until 3) {
            bestStars[i] = prefs.getInt("stars" + i, 0)
            staffSaved[i] = prefs.getInt("staff" + i, 0)
            perks[i] = prefs.getInt("perk" + i, 0)
        }
    }

    fun saveNow() {
        val ed = prefs.edit()
        ed.putInt("bank", bank)
        ed.putInt("unlocked", unlocked)
        ed.putLong("last", lastCollect)
        for (i in 0 until 3) {
            ed.putInt("stars" + i, bestStars[i])
            ed.putInt("staff" + i, staffSaved[i])
            ed.putInt("perk" + i, perks[i])
        }
        ed.apply()
    }

    private fun idleRatePerSec(): Double {
        var r = 0.0
        for (i in levels.indices) {
            if (bestStars[i] > 0) {
                r += levels[i].idlePerMin / 60.0 * (1.0 + 0.25 * staffSaved[i]) * (0.75 + 0.25 * bestStars[i])
            }
        }
        return r
    }

    private fun pendingIdle(): Int {
        val secs = min((System.currentTimeMillis() - lastCollect) / 1000.0, 4 * 3600.0)
        return (idleRatePerSec() * max(0.0, secs)).toInt()
    }

    private fun collectIdle() {
        bank += pendingIdle()
        lastCollect = System.currentTimeMillis()
        saveNow()
    }

    private fun perkCost(level: Int): Int = 150 * (1 shl level)

    private fun buyPerk(i: Int) {
        val lv = perks[i]
        if (lv >= 5) return
        val cost = perkCost(lv)
        if (bank >= cost) {
            bank -= cost
            perks[i]++
            saveNow()
            toast = perkNames[i] + " upgraded!"
        } else {
            toast = "Not enough bank money"
        }
        toastT = 1.8f
    }

    private fun plainPrice(): Int =
        (cfg.price * (1f + 0.25f * recipeLevel) * (1f + 0.08f * perks[2])).toInt()

    private fun topPrice(): Int = (plainPrice() * 2.2f).toInt()

    // ----------------------------------------------------------------- setup
    private fun resetLevel() {
        ovens.clear()
        ovens.add(Oven(RectF(70f, 640f, 290f, 780f), RectF(70f, 790f, 290f, 910f), true))
        ovens.add(Oven(RectF(330f, 640f, 550f, 780f), RectF(330f, 790f, 550f, 910f), false))
        station.unlocked = false
        station.queue = 0
        station.progress = 0f
        station.stock = 0

        pads.clear()
        pads.add(Pad(RectF(330f, 790f, 550f, 910f), "2nd Oven", 3, 80, 1))
        pads.add(Pad(RectF(620f, 790f, 940f, 910f), "Toppings", 4, 150, 1))
        val cols = floatArrayOf(70f, 370f, 670f)
        fun addPad(row: Int, col: Int, title: String, kind: Int, cost: Int, maxL: Int) {
            val top = 1000f + row * 180f
            pads.add(Pad(RectF(cols[col], top, cols[col] + 260f, top + 150f), title, kind, cost, maxL))
        }
        addPad(0, 0, "Oven Speed", 0, 40, 3)
        addPad(0, 1, "Carry +3", 1, 50, 3)
        addPad(0, 2, "Run Speed", 2, 45, 3)
        addPad(1, 0, "Recipe +25%", 5, 70, 3)
        addPad(1, 1, "Hire Chef", 6, 120, 3)
        addPad(1, 2, "Hire Cashier", 7, 100, 1)
        addPad(2, 0, "Train Staff", 8, 90, 3)
        addPad(2, 1, "Topping Speed", 9, 70, 2)

        cars.clear()
        staffList.clear()
        popups.clear()
        px = 585f
        py = 950f
        facing = 1f
        carriedPlain = 0
        carriedTop = 0
        capacity = 4
        moveSpeed = 340f
        ovenInterval = 2.8f * (1f - 0.08f * perks[1])
        stationInterval = 2.0f
        recipeLevel = 0
        staffSkill = 0
        wallet = 40 * perks[0]
        cashPile = 0
        earned = 0
        served = 0
        spawned = 0
        spawnTimer = 1f
        pickupTimer = 0f
        dropTimer = 0f
        stationTimer = 0f
        levelTime = 0f
        completed = false
        completeTimer = 0f
        lastReward = 0
        toast = "Grab pizzas and serve the cars!"
        toastT = 3.5f
    }

    private fun startLevel(i: Int) {
        levelIndex = i
        resetLevel()
        screen = 1
    }

    private fun goMenu() {
        screen = 0
        joyActive = false
        jx = 0f
        jy = 0f
        saveNow()
    }

    fun onBack(): Boolean {
        if (screen == 1) {
            goMenu()
            return true
        }
        return false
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
    private fun carried(): Int = carriedPlain + carriedTop

    private fun frontCar(): Car? = cars.firstOrNull { it.state != 2 }

    private fun atCounter(car: Car): Boolean =
        abs(car.x - car.targetX) < 3f && car.targetX == carSpots[0]

    private fun padActive(pad: Pad): Boolean = pad.kind != 9 || station.unlocked

    private fun update(dt: Float) {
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
            if (!hitsSolid(nx, py)) px = nx
            facing = if (mx > 0f) 1f else -1f
        }
        if (my != 0f) {
            val ny = (py + my).coerceIn(470f, 1690f)
            if (!hitsSolid(px, ny)) py = ny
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

        // topping station
        if (station.unlocked) {
            if (station.queue > 0 && station.stock < stationMax) {
                station.progress += dt / stationInterval
                if (station.progress >= 1f) {
                    station.progress = 0f
                    station.queue--
                    station.stock++
                }
            } else {
                station.progress = 0f
            }
        }

        // pick up pizzas
        pickupTimer -= dt
        if (pickupTimer <= 0f && carried() < capacity) {
            var done = false
            for (o in ovens) {
                if (o.unlocked && o.stock > 0 && o.zone.contains(px, py)) {
                    o.stock--
                    carriedPlain++
                    done = true
                    break
                }
            }
            if (!done && station.unlocked && station.stock > 0 && station.outZone.contains(px, py)) {
                station.stock--
                carriedTop++
                done = true
            }
            if (done) pickupTimer = 0.12f
        }

        // put plain pizzas on the topping station
        stationTimer -= dt
        if (station.unlocked && carriedPlain > 0 && station.queue < 6 &&
            stationTimer <= 0f && station.inZone.contains(px, py)
        ) {
            carriedPlain--
            station.queue++
            stationTimer = 0.15f
        }

        // serve the front car
        dropTimer -= dt
        val front = frontCar()
        if (front != null && atCounter(front) && dropTimer <= 0f && dropZone.contains(px, py)) {
            var did = false
            if (front.recvTop < front.needTop && carriedTop > 0) {
                carriedTop--
                front.recvTop++
                did = true
            } else if (front.recvPlain < front.needPlain) {
                if (carriedPlain > 0) {
                    carriedPlain--
                    front.recvPlain++
                    did = true
                } else if (carriedTop > 0) {
                    carriedTop--
                    front.recvPlain++
                    did = true
                }
            }
            if (did) {
                dropTimer = 0.18f
                checkDone(front)
            }
        }

        // collect cash
        if (cashPile > 0 && cashZone.contains(px, py)) collectCash(px, py - 120f)

        // pads (upgrades)
        for (pad in pads) {
            if (pad.level >= pad.maxLevel || !padActive(pad)) continue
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

        // staff
        for (s in staffList) {
            if (s.isChef) updateChef(s, dt) else updateCashier(s, dt)
        }

        // spawn cars
        spawnTimer -= dt
        val active = cars.count { it.state != 2 }
        if (spawnTimer <= 0f && active < 3 && served + active < cfg.goal) {
            val n = if (spawned < 2) 1 else 1 + Random.nextInt(cfg.maxOrder)
            var top = 0
            if (station.unlocked) {
                for (i in 0 until n) {
                    if (Random.nextFloat() < cfg.toppedChance) top++
                }
            }
            cars.add(Car(-140f, n - top, top, carColors[Random.nextInt(carColors.size)]))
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

    private fun checkDone(car: Car) {
        if (car.recvPlain >= car.needPlain && car.recvTop >= car.needTop) finishOrder(car)
    }

    private fun finishOrder(car: Car) {
        car.state = 2
        served++
        val tip = if (Random.nextInt(3) == 0) plainPrice() / 2 else 0
        val pay = car.needPlain * plainPrice() + car.needTop * topPrice() + tip
        cashPile += pay
        popups.add(Popup(car.x, 120f, "+$" + pay, k(0xFFFFB300)))
        if (served >= cfg.goal) {
            completed = true
            completeTimer = 0f
            onLevelComplete()
        }
    }

    private fun collectCash(x: Float, y: Float) {
        wallet += cashPile
        earned += cashPile
        popups.add(Popup(x, y, "+$" + cashPile, k(0xFF2E9E3F)))
        cashPile = 0
    }

    private fun onLevelComplete() {
        collectIdle()
        stars = if (levelTime < cfg.goal * 11f) 3 else if (levelTime < cfg.goal * 17f) 2 else 1
        val i = levelIndex
        if (stars > bestStars[i]) bestStars[i] = stars
        if (staffList.size > staffSaved[i]) staffSaved[i] = staffList.size
        if (i + 1 < levels.size && unlocked < i + 2) unlocked = i + 2
        lastReward = 40 * (i + 1) * stars
        bank += lastReward
        saveNow()
    }

    private fun applyUpgrade(pad: Pad) {
        when (pad.kind) {
            0 -> ovenInterval *= 0.75f
            1 -> capacity += 3
            2 -> moveSpeed += 60f
            3 -> ovens[1].unlocked = true
            4 -> station.unlocked = true
            5 -> recipeLevel++
            6 -> staffList.add(Staff(true, 585f, 610f))
            7 -> staffList.add(Staff(false, 390f, 618f))
            8 -> staffSkill++
            9 -> stationInterval *= 0.75f
        }
        toast = "Upgraded: " + pad.title
        toastT = 1.8f
    }

    // ----------------------------------------------------------------- staff
    private fun staffSpeed(): Float = 230f * (1f + 0.3f * staffSkill)

    private fun chefCapacity(): Int = 3 + staffSkill

    private fun startRoute(s: Staff, pts: FloatArray) {
        s.route = pts
        s.idx = 0
    }

    private fun followRoute(s: Staff, dt: Float): Boolean {
        if (s.idx >= s.route.size / 2) return true
        val tx = s.route[s.idx * 2]
        val ty = s.route[s.idx * 2 + 1]
        val dx = tx - s.x
        val dy = ty - s.y
        val dist = sqrt(dx * dx + dy * dy)
        val step = staffSpeed() * dt
        if (dist <= step) {
            s.x = tx
            s.y = ty
            s.idx++
        } else {
            s.x += dx / dist * step
            s.y += dy / dist * step
            if (abs(dx) > 1f) s.facing = if (dx > 0f) 1f else -1f
        }
        return s.idx >= s.route.size / 2
    }

    private fun updateChef(s: Staff, dt: Float) {
        val front = frontCar()
        val needsPlain = front != null && atCounter(front) && front.recvPlain < front.needPlain
        when (s.state) {
            0 -> {
                if (needsPlain) {
                    var best = -1
                    for (i in ovens.indices) {
                        val o = ovens[i]
                        if (o.unlocked && o.stock > 0 && (best < 0 || o.stock > ovens[best].stock)) best = i
                    }
                    if (best >= 0) {
                        s.ovenIdx = best
                        startRoute(s, floatArrayOf(585f, 610f, 585f, 850f, ovens[best].zone.centerX(), 850f))
                        s.state = 1
                    }
                }
            }
            1 -> {
                if (followRoute(s, dt)) {
                    val o = ovens[s.ovenIdx]
                    val take = min(chefCapacity(), o.stock)
                    o.stock -= take
                    s.cargo = take
                    if (s.cargo > 0) {
                        startRoute(s, floatArrayOf(585f, 850f, 585f, 610f, dropZone.centerX(), dropZone.centerY()))
                        s.state = 2
                    } else {
                        s.state = 0
                    }
                }
            }
            2 -> {
                if (followRoute(s, dt)) {
                    s.state = 3
                    s.timer = 0f
                }
            }
            3 -> {
                s.timer -= dt
                if (s.cargo > 0 && needsPlain && s.timer <= 0f && front != null) {
                    s.cargo--
                    front.recvPlain++
                    s.timer = 0.25f
                    checkDone(front)
                }
                if (s.cargo <= 0) s.state = 0
            }
        }
    }

    private fun updateCashier(s: Staff, dt: Float) {
        s.timer -= dt
        if (s.timer <= 0f && cashPile > 0) {
            collectCash(s.x, s.y - 110f)
            s.timer = 1.0f / (1f + 0.3f * staffSkill)
        }
    }

    // --------------------------------------------------------------- helpers
    private fun hitsSolid(x: Float, y: Float): Boolean {
        for (o in ovens) {
            if (hitsRect(x, y, o.rect)) return true
        }
        return hitsRect(x, y, station.rect)
    }

    private fun hitsRect(x: Float, y: Float, r: RectF): Boolean {
        val cx = x.coerceIn(r.left, r.right)
        val cy = y.coerceIn(r.top, r.bottom)
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy < 28f * 28f
    }

    private fun hintTarget(): RectF? {
        val front = frontCar()
        if (carried() > 0 && front != null) return dropZone
        if (cashPile > 0) return cashZone
        if (carried() < capacity) {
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
        if (screen == 0) {
            if (e.actionMasked == MotionEvent.ACTION_UP) menuTap(e.x, e.y)
            return true
        }
        if (completed && completeTimer > 1.4f) {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                if (btnNext.contains(e.x, e.y)) {
                    if (levelIndex + 1 < levels.size) startLevel(levelIndex + 1) else goMenu()
                } else if (btnReplay.contains(e.x, e.y)) {
                    resetLevel()
                } else if (btnMenu.contains(e.x, e.y)) {
                    goMenu()
                }
            }
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (menuBtn.contains(e.x, e.y)) {
                    menuDown = true
                } else {
                    joyActive = true
                    joyBaseX = e.x
                    joyBaseY = e.y
                    joyKnobX = e.x
                    joyKnobY = e.y
                    jx = 0f
                    jy = 0f
                }
            }
            MotionEvent.ACTION_MOVE -> if (joyActive) moveJoy(e.x, e.y)
            MotionEvent.ACTION_UP -> {
                if (menuDown) {
                    menuDown = false
                    if (menuBtn.contains(e.x, e.y)) goMenu()
                }
                joyActive = false
                jx = 0f
                jy = 0f
            }
            MotionEvent.ACTION_CANCEL -> {
                menuDown = false
                joyActive = false
                jx = 0f
                jy = 0f
            }
        }
        return true
    }

    private fun menuTap(x: Float, y: Float) {
        if (collectRect.contains(x, y)) {
            val pend = pendingIdle()
            if (pend >= 1) {
                collectIdle()
                toast = "Collected $" + pend
            } else {
                toast = "Nothing to collect yet"
            }
            toastT = 1.8f
            return
        }
        for (i in levels.indices) {
            if (levelRects[i].contains(x, y)) {
                if (i < unlocked) {
                    startLevel(i)
                } else {
                    toast = "Complete " + levels[i - 1].name + " first"
                    toastT = 1.8f
                }
                return
            }
        }
        for (i in 0 until 3) {
            if (perkRects[i].contains(x, y)) {
                buyPerk(i)
                return
            }
        }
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
        time += dt
        if (toastT > 0f) toastT -= dt

        if (screen == 0) {
            drawMenu(canvas)
        } else {
            update(dt)
            canvas.drawColor(cfg.grass)
            canvas.save()
            canvas.translate(ox, oy)
            canvas.scale(sc, sc)
            drawWorld(canvas)
            canvas.restore()
            drawHud(canvas)
            if (completed && completeTimer > 1.4f) drawComplete(canvas)
        }
        drawToast(canvas)
        postInvalidateOnAnimation()
    }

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

    private fun drawPizza(c: Canvas, x: Float, y: Float, r: Float, topped: Boolean) {
        circle(c, x, y, r, if (topped) k(0xFFB8741F) else k(0xFFD9923A))
        circle(c, x, y, r * 0.86f, k(0xFFD6422C))
        circle(c, x, y, r * 0.74f, k(0xFFF7C95A))
        val pep = k(0xFFC0392B)
        circle(c, x - r * 0.3f, y - r * 0.2f, r * 0.2f, pep)
        circle(c, x + r * 0.28f, y - r * 0.1f, r * 0.2f, pep)
        circle(c, x, y + r * 0.3f, r * 0.2f, pep)
        if (topped) {
            circle(c, x + r * 0.38f, y + r * 0.32f, r * 0.17f, k(0xFFF1E6D6))
            circle(c, x - r * 0.4f, y + r * 0.3f, r * 0.15f, k(0xFF3E9B4F))
            circle(c, x + r * 0.05f, y - r * 0.5f, r * 0.15f, k(0xFF3E9B4F))
            circle(c, x - r * 0.05f, y + r * 0.02f, r * 0.14f, k(0xFFF1E6D6))
        }
    }

    private fun drawTree(c: Canvas, x: Float, y: Float) {
        rr(c, x - 9f, y, x + 9f, y + 50f, 4f, k(0xFF8D5A2B))
        circle(c, x, y - 8f, 42f, k(0xFF3E9B4F))
        circle(c, x - 18f, y + 6f, 26f, k(0xFF4CAF5D))
        circle(c, x + 18f, y + 4f, 28f, k(0xFF45A556))
    }

    private fun drawLock(c: Canvas, cx: Float, cy: Float) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = 8f
        p.color = k(0xFFFFFFFF)
        tmp.set(cx - 16f, cy - 44f, cx + 16f, cy - 8f)
        c.drawArc(tmp, 180f, 180f, false, p)
        rr(c, cx - 24f, cy - 20f, cx + 24f, cy + 20f, 6f, k(0xFFFFFFFF))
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
                p.color = if ((i + j) % 2 == 0) cfg.floorA else cfg.floorB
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
        drawPizza(c, dropZone.centerX(), dropZone.centerY(), 36f, false)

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

        // ovens + pickup zones
        for (o in ovens) {
            drawOven(c, o)
            if (o.unlocked) {
                rr(c, o.zone.left, o.zone.top, o.zone.right, o.zone.bottom, 18f, k(0x55FFB74D))
                dashP.color = k(0xFFFF9800)
                c.drawRoundRect(o.zone, 18f, 18f, dashP)
                for (i in 0 until o.stock) {
                    val gx = o.zone.left + 32f + (i % 5) * 39f
                    val gy = o.zone.top + 40f + (i / 5) * 46f
                    drawPizza(c, gx, gy, 17f, false)
                }
            }
        }

        drawStation(c)

        // upgrade pads
        for (pad in pads) drawPad(c, pad)

        // cars
        for (car in cars) drawCar(c, car)

        // staff
        for (s in staffList) {
            if (s.isChef) {
                drawPerson(c, s.x, s.y, s.facing, k(0xFFFFFFFF), k(0xFFF5F5F5), s.cargo, 0, false)
            } else {
                drawPerson(c, s.x, s.y, s.facing, k(0xFF43A047), k(0xFF2E7D32), 0, 0, false)
            }
        }

        drawPerson(c, px, py, facing, k(0xFF3D7BEA), k(0xFFE53935), carriedPlain, carriedTop, carried() >= capacity)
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
            if (o.stock < ovenMax) drawPizza(c, r.centerX(), r.top + 100f, 8f + 22f * o.progress, false)
            rr(c, r.left + 20f, r.top - 24f, r.right - 20f, r.top - 8f, 8f, k(0xFF37393F))
            if (o.progress > 0.02f) {
                rr(c, r.left + 20f, r.top - 24f, r.left + 20f + (r.width() - 40f) * o.progress, r.top - 8f, 8f, k(0xFF66BB6A))
            }
        } else {
            rr(c, r.left + 30f, r.top + 62f, r.right - 30f, r.bottom - 14f, 16f, k(0xFF7C818C))
            drawLock(c, r.centerX(), r.top + 105f)
        }
    }

    private fun drawStation(c: Canvas) {
        val s = station
        val r = s.rect
        val on = s.unlocked
        rr(c, r.left, r.top, r.right, r.bottom, 22f, if (on) k(0xFF8D6E63) else k(0xFFB0A8A3))
        rr(c, r.left + 10f, r.top + 10f, r.right - 10f, r.top + 50f, 14f, if (on) k(0xFFA1887F) else k(0xFFC4BDB8))
        if (!on) {
            drawLock(c, r.centerX(), r.top + 105f)
            return
        }
        text(c, "TOPPINGS", r.centerX(), r.top + 40f, 26f, k(0xFFFFFFFF))
        val bx = floatArrayOf(r.left + 70f, r.centerX(), r.right - 70f)
        val bc = intArrayOf(k(0xFFC0392B), k(0xFFF1E6D6), k(0xFF3E9B4F))
        for (i in 0 until 3) {
            circle(c, bx[i], r.top + 100f, 30f, k(0xFF5D4037))
            circle(c, bx[i], r.top + 100f, 22f, bc[i])
        }
        // progress bar
        rr(c, r.left + 20f, r.top - 24f, r.right - 20f, r.top - 8f, 8f, k(0xFF37393F))
        if (s.progress > 0.02f) {
            rr(c, r.left + 20f, r.top - 24f, r.left + 20f + (r.width() - 40f) * s.progress, r.top - 8f, 8f, k(0xFF66BB6A))
        }
        // input zone
        val z = s.inZone
        rr(c, z.left, z.top, z.right, z.bottom, 18f, k(0x5590CAF9))
        dashP.color = k(0xFF1E88E5)
        c.drawRoundRect(z, 18f, 18f, dashP)
        drawPizza(c, z.left + 42f, z.centerY(), 24f, false)
        text(c, "x" + s.queue, z.centerX() + 34f, z.centerY() + 12f, 36f, k(0xFF0D47A1))
        // output zone
        val o = s.outZone
        rr(c, o.left, o.top, o.right, o.bottom, 18f, k(0x55FFB74D))
        dashP.color = k(0xFFFF9800)
        c.drawRoundRect(o, 18f, 18f, dashP)
        for (i in 0 until s.stock) {
            drawPizza(c, o.left + 26f + (i % 4) * 33f, o.top + 36f + (i / 4) * 48f, 14f, true)
        }
    }

    private fun drawPad(c: Canvas, pad: Pad) {
        if (!padActive(pad)) return
        val r = pad.rect
        if (pad.level >= pad.maxLevel) {
            if (pad.kind == 3 || pad.kind == 4) return
            rr(c, r.left, r.top, r.right, r.bottom, 20f, k(0x66FFFFFF))
            text(c, pad.title, r.centerX(), r.top + 40f, 28f, k(0xFF6D6D6D))
            text(c, "MAX", r.centerX(), r.centerY() + 22f, 50f, k(0xFF43A047))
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
        text(c, pad.title, r.centerX(), r.top + 38f, 28f, k(0xFF37474F))
        text(c, "$" + (cost - pad.paid), r.centerX(), r.centerY() + 22f, 52f, k(0xFFEF6C00))
        if (pad.maxLevel > 1) {
            for (i in 0 until pad.maxLevel) {
                val dx = r.centerX() + (i - (pad.maxLevel - 1) / 2f) * 34f
                circle(c, dx, r.bottom - 20f, 9f, if (i < pad.level) k(0xFF43A047) else k(0xFFB0BEC5))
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
        val rp = car.needPlain - car.recvPlain
        val rt = car.needTop - car.recvTop
        if (car.state != 2 && (rp > 0 || rt > 0)) {
            val both = rp > 0 && rt > 0
            val half = if (both) 92f else 52f
            rr(c, x - half, 62f, x + half, 124f, 20f, k(0xFFFFFFFF))
            path.reset()
            path.moveTo(x - 10f, 124f)
            path.lineTo(x + 10f, 124f)
            path.lineTo(x, 138f)
            path.close()
            p.style = Paint.Style.FILL
            p.color = k(0xFFFFFFFF)
            c.drawPath(path, p)
            if (both) {
                drawPizza(c, x - 66f, 93f, 18f, false)
                text(c, "x" + rp, x - 34f, 105f, 32f, k(0xFF3E2723))
                drawPizza(c, x + 20f, 93f, 18f, true)
                text(c, "x" + rt, x + 56f, 105f, 32f, k(0xFF3E2723))
            } else if (rp > 0) {
                drawPizza(c, x - 20f, 93f, 20f, false)
                text(c, "x" + rp, x + 22f, 106f, 36f, k(0xFF3E2723))
            } else {
                drawPizza(c, x - 20f, 93f, 20f, true)
                text(c, "x" + rt, x + 22f, 106f, 36f, k(0xFF3E2723))
            }
        }
    }

    private fun drawPerson(
        c: Canvas, x: Float, y: Float, face: Float, shirt: Int, hat: Int,
        plain: Int, top: Int, maxLabel: Boolean
    ) {
        p.style = Paint.Style.FILL
        p.color = k(0x33000000)
        c.drawOval(x - 30f, y + 6f, x + 30f, y + 26f, p)
        val pants = k(0xFF2B3A67)
        rr(c, x - 20f, y - 4f, x - 4f, y + 20f, 6f, pants)
        rr(c, x + 4f, y - 4f, x + 20f, y + 20f, 6f, pants)
        rr(c, x - 26f, y - 46f, x + 26f, y + 4f, 16f, shirt)
        rr(c, x - 14f, y - 30f, x + 14f, y + 4f, 8f, k(0x33FFFFFF))
        circle(c, x, y - 62f, 22f, k(0xFFFFCF9E))
        p.style = Paint.Style.FILL
        p.color = hat
        tmp.set(x - 24f, y - 88f, x + 24f, y - 40f)
        c.drawArc(tmp, 180f, 180f, true, p)
        val bl = if (face > 0f) x + 2f else x - 32f
        rr(c, bl, y - 68f, bl + 30f, y - 60f, 4f, hat)
        val ex = x + face * 8f
        circle(c, ex - 5f, y - 56f, 2.8f, k(0xFF3E2723))
        circle(c, ex + 7f, y - 56f, 2.8f, k(0xFF3E2723))
        val total = plain + top
        for (i in 0 until total) {
            val bottom = y - 92f - i * 15f
            rr(c, x - 30f, bottom - 14f, x + 30f, bottom, 5f, if (i % 2 == 0) k(0xFFF1E4C8) else k(0xFFE3CDA0))
            rr(c, x - 30f, bottom - 14f, x + 30f, bottom - 10f, 3f, if (i >= plain) k(0xFF43A047) else k(0xFFE53935))
        }
        if (maxLabel) {
            text(c, "MAX", x, y - 92f - total * 15f - 10f, 30f, k(0xFFFF6A00))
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
        val ww = 124f * d
        rr(c, 14f * d, top, 14f * d + ww, top + 44f * d, 22f * d, k(0xAA000000))
        circle(c, 14f * d + 24f * d, top + 22f * d, 15f * d, k(0xFFFFC107))
        text(c, "$", 14f * d + 24f * d, top + 29f * d, 20f * d, k(0xFF7A5200))
        text(c, wallet.toString(), 14f * d + 46f * d, top + 30f * d, 20f * d, k(0xFFFFFFFF), Paint.Align.LEFT)

        // goal
        val gw = 160f * d
        val gl = w - 14f * d - gw
        rr(c, gl, top, w - 14f * d, top + 44f * d, 22f * d, k(0xAA000000))
        text(
            c, "Level " + cfg.number + "   " + served + "/" + cfg.goal,
            gl + 16f * d, top + 19f * d, 13f * d, k(0xFFFFFFFF), Paint.Align.LEFT
        )
        val bl = gl + 16f * d
        val br = w - 14f * d - 16f * d
        rr(c, bl, top + 26f * d, br, top + 36f * d, 5f * d, k(0xFF424242))
        val f = (served.toFloat() / cfg.goal).coerceIn(0f, 1f)
        if (f > 0f) rr(c, bl, top + 26f * d, bl + (br - bl) * f, top + 36f * d, 5f * d, k(0xFF66BB6A))

        // menu button
        val mcx = (14f * d + ww + gl) / 2f
        val mcy = top + 22f * d
        menuBtn.set(mcx - 22f * d, mcy - 22f * d, mcx + 22f * d, mcy + 22f * d)
        circle(c, mcx, mcy, 17f * d, k(0xAA000000))
        rr(c, mcx - 7f * d, mcy - 8f * d, mcx - 2f * d, mcy + 8f * d, 2f * d, k(0xFFFFFFFF))
        rr(c, mcx + 2f * d, mcy - 8f * d, mcx + 7f * d, mcy + 8f * d, 2f * d, k(0xFFFFFFFF))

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
        val cy = height * 0.88f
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
        val ph = 396f * d
        val l = (width - pw) / 2f
        val t = (height - ph) / 2f
        val cx = width / 2f
        rr(c, l, t, l + pw, t + ph, 28f * d, k(0xFFFFF8E7))
        text(c, "LEVEL " + cfg.number + " COMPLETE!", cx, t + 52f * d, 26f * d, k(0xFFD2541B))
        for (i in 0 until 3) {
            drawStar(c, cx + (i - 1) * 74f * d, t + 118f * d, 30f * d, if (i < stars) k(0xFFFFC107) else k(0xFFCFC6B4))
        }
        val m = levelTime.toInt() / 60
        val s = levelTime.toInt() % 60
        text(
            c, "Time " + String.format(Locale.US, "%d:%02d", m, s) + "     Earned $" + earned,
            cx, t + 184f * d, 16f * d, k(0xFF5A4A3A)
        )
        text(c, "Bank reward  +$" + lastReward, cx, t + 208f * d, 16f * d, k(0xFF2E7D32))
        btnNext.set(l + 28f * d, t + 226f * d, l + pw - 28f * d, t + 276f * d)
        btnReplay.set(l + 28f * d, t + 286f * d, l + pw - 28f * d, t + 326f * d)
        btnMenu.set(l + 28f * d, t + 336f * d, l + pw - 28f * d, t + 376f * d)
        val hasNext = levelIndex + 1 < levels.size
        rr(c, btnNext.left, btnNext.top, btnNext.right, btnNext.bottom, 25f * d, k(0xFF43A047))
        text(c, if (hasNext) "NEXT LEVEL" else "MENU", btnNext.centerX(), btnNext.centerY() + 8f * d, 22f * d, k(0xFFFFFFFF))
        rr(c, btnReplay.left, btnReplay.top, btnReplay.right, btnReplay.bottom, 20f * d, k(0xFFFF9800))
        text(c, "REPLAY", btnReplay.centerX(), btnReplay.centerY() + 6f * d, 17f * d, k(0xFFFFFFFF))
        rr(c, btnMenu.left, btnMenu.top, btnMenu.right, btnMenu.bottom, 20f * d, k(0xFF8D6E63))
        text(c, "MENU", btnMenu.centerX(), btnMenu.centerY() + 6f * d, 17f * d, k(0xFFFFFFFF))
    }

    // ------------------------------------------------------------------ menu
    private fun drawMenu(c: Canvas) {
        val d = density
        val m = d * min(1f, height / (790f * d))
        val w = width.toFloat()
        val y0 = 24f * m
        val white = k(0xFFFFFFFF)
        val dark = k(0xFF4E342E)
        val soft = k(0xFF8D6E63)

        c.drawColor(k(0xFFFFA24A))
        circle(c, w * 0.88f, y0 + 90f * m, 150f * m, k(0x22FFFFFF))
        circle(c, w * 0.08f, y0 + 480f * m, 120f * m, k(0x18FFFFFF))
        val cx = w / 2f
        drawPizza(c, cx, y0 + 40f * m, 30f * m, true)
        text(c, "PIZZA RUSH", cx, y0 + 118f * m, 36f * m, white)

        // bank card
        val pending = pendingIdle()
        rr(c, 24f * m, y0 + 136f * m, w - 24f * m, y0 + 206f * m, 20f * m, k(0xAA5D2E00))
        text(c, "BANK", 44f * m, y0 + 158f * m, 12f * m, k(0xFFFFD9A8), Paint.Align.LEFT)
        text(c, "$" + bank, 44f * m, y0 + 186f * m, 26f * m, white, Paint.Align.LEFT)
        text(
            c, "+$" + (idleRatePerSec() * 60.0).toInt() + "/min idle",
            44f * m, y0 + 200f * m, 11f * m, k(0xFFFFD9A8), Paint.Align.LEFT
        )
        collectRect.set(w - 24f * m - 150f * m, y0 + 146f * m, w - 36f * m, y0 + 196f * m)
        val ready = pending >= 1
        rr(c, collectRect.left, collectRect.top, collectRect.right, collectRect.bottom, 16f * m,
            if (ready) k(0xFF43A047) else k(0xFF8D8D8D))
        text(c, "COLLECT", collectRect.centerX(), collectRect.top + 22f * m, 14f * m, white)
        text(c, "+$" + pending, collectRect.centerX(), collectRect.top + 40f * m, 14f * m,
            if (ready) k(0xFFFFF59D) else k(0xFFDDDDDD))

        // restaurants
        text(c, "RESTAURANTS", 28f * m, y0 + 232f * m, 13f * m, k(0xFFFFF3E0), Paint.Align.LEFT)
        for (i in levels.indices) {
            val top = y0 + (242f + i * 80f) * m
            val r = levelRects[i]
            r.set(24f * m, top, w - 24f * m, top + 72f * m)
            val open = i < unlocked
            rr(c, r.left, r.top, r.right, r.bottom, 18f * m, if (open) k(0xFFFFF8E7) else k(0xFFD8C7AE))
            circle(c, r.left + 36f * m, r.centerY(), 22f * m, if (open) k(0xFFFF7043) else k(0xFF9E9E9E))
            text(c, (i + 1).toString(), r.left + 36f * m, r.centerY() + 8f * m, 22f * m, white)
            text(c, levels[i].name, r.left + 72f * m, r.top + 28f * m, 18f * m, dark, Paint.Align.LEFT)
            if (open) {
                for (s in 0 until 3) {
                    drawStar(c, r.left + 84f * m + s * 26f * m, r.top + 50f * m, 10f * m,
                        if (s < bestStars[i]) k(0xFFFFC107) else k(0xFFCFC6B4))
                }
                text(c, "Serve " + levels[i].goal, r.right - 16f * m, r.top + 56f * m, 13f * m, soft, Paint.Align.RIGHT)
            } else {
                text(c, "LOCKED", r.right - 16f * m, r.centerY() + 6f * m, 14f * m, k(0xFF6D6D6D), Paint.Align.RIGHT)
            }
        }

        // perks
        text(c, "UPGRADES", 28f * m, y0 + 502f * m, 13f * m, k(0xFFFFF3E0), Paint.Align.LEFT)
        for (i in 0 until 3) {
            val top = y0 + (512f + i * 68f) * m
            rr(c, 24f * m, top, w - 24f * m, top + 60f * m, 16f * m, k(0xFFFFF8E7))
            val lv = perks[i]
            text(c, perkNames[i] + "  Lv " + lv, 40f * m, top + 24f * m, 16f * m, dark, Paint.Align.LEFT)
            text(c, perkDescs[i], 40f * m, top + 44f * m, 11f * m, soft, Paint.Align.LEFT)
            val b = perkRects[i]
            b.set(w - 36f * m - 104f * m, top + 10f * m, w - 36f * m, top + 50f * m)
            val maxed = lv >= 5
            val can = !maxed && bank >= perkCost(lv)
            rr(c, b.left, b.top, b.right, b.bottom, 14f * m,
                if (maxed) k(0xFF9E9E9E) else if (can) k(0xFF43A047) else k(0xFFBDBDBD))
            text(c, if (maxed) "MAX" else "$" + perkCost(lv), b.centerX(), b.centerY() + 6f * m, 16f * m, white)
        }

        text(c, "Finish levels and hire staff to earn idle income", cx, y0 + 742f * m, 11f * m, k(0xFFFFF3E0))
    }
}
