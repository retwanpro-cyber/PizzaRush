package com.pizzarush.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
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
        val diningA: Int,
        val diningB: Int,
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

    // kind: 0 oven speed, 1 capacity, 2 run speed, 3 2nd oven, 4 topping station, 5 recipe,
    //       6 hire chef, 7 hire cashier, 8 train staff, 9 topping speed, 10 hire cleaner,
    //       11 install table (tag = table index), 12 install first oven, 13 open counter
    private class Pad(
        val rect: RectF,
        val title: String,
        val kind: Int,
        val baseCost: Int,
        val maxLevel: Int,
        val tag: Int = 0,
        val gated: Boolean = true
    ) {
        var level = 0
        var paid = 0
        var needLeave = false
        fun cost(): Int = (baseCost * (1f + level * 0.75f)).toInt()
    }

    private class Table(val cx: Float, val cy: Float, val col: Int) {
        var installed = false
        var state = 0           // 0 free, 1 busy, 2 dirty
        var tip = 0
        var claimed = false
        val chairX: Float = if (col == 0) cx - 85f else cx + 85f
        val gapY: Float = cy - 100f
        val rect = RectF(cx - 55f, cy - 38f, cx + 55f, cy + 38f)
        val zone = RectF(cx - 125f, cy - 80f, cx + 125f, cy + 80f)
    }

    private class Customer(var x: Float, var y: Float, val shirt: Int, val needPlain: Int, val needTop: Int) {
        var state = 0           // 0 queue, 1 walking, 2 eating
        var recvPlain = 0
        var recvTop = 0
        var table = -1
        var exiting = false
        var route = FloatArray(0)
        var idx = 0
        var timer = 0f
        var heart = 0f
        var carry = 0
        var tip = 0
        var face = 1f
    }

    // role: 0 chef, 1 cashier, 2 cleaner
    private class Staff(val role: Int, var x: Float, var y: Float) {
        var facing = 1f
        var state = 0
        var route = FloatArray(0)
        var idx = 0
        var cargo = 0
        var timer = 0f
        var ovenIdx = 0
        var tableIdx = 0
    }

    private class Popup(val x: Float, var y: Float, val text: String, val color: Int) {
        var t = 0f
    }

    private class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float, val color: Int) {
        var life = 1.8f
    }

    // ---------------------------------------------------------------- config
    private val levels = listOf(
        LevelConfig(1, "Downtown Slice", 12, 3.5f, 5.5f, 3, 15, 0.25f,
            k(0xFFEADCDC), k(0xFFE3D2D2), k(0xFFF3D9B8), k(0xFFEBCB9F), k(0xFF7CC66B), 24),
        LevelConfig(2, "Beach Pizzeria", 20, 3.0f, 4.8f, 4, 18, 0.35f,
            k(0xFFF3EBD2), k(0xFFEBE0C0), k(0xFFFFE9B8), k(0xFFFAD98F), k(0xFFF2D49B), 54),
        LevelConfig(3, "Mall Plaza", 30, 2.6f, 4.2f, 5, 22, 0.40f,
            k(0xFFE3EAF2), k(0xFFD2DCE8), k(0xFFD9E3EC), k(0xFFC7D5E2), k(0xFF8FBF86), 110)
    )
    private var levelIndex = 0
    private val cfg: LevelConfig get() = levels[levelIndex]

    private val perkNames = arrayOf("Head Start", "Hot Ovens", "Premium Cheese")
    private val perkDescs = arrayOf(
        "Start each level with +\$40 cash",
        "Ovens bake 8% faster",
        "Pizzas sell for 8% more"
    )
    private val tips = arrayOf(
        "Serve customers fast to earn more",
        "Clean dirty tables to collect tips",
        "Hire staff to earn while you are away",
        "Upgrade your oven to bake faster"
    )

    private val WW = 1000f
    private val WH = 2500f
    private val density = context.resources.displayMetrics.density
    private val ovenMax = 10
    private val stationMax = 8
    private val queueY0 = 770f
    private val queueX = 860f

    private fun k(v: Long): Int = v.toInt()

    private val shirts = intArrayOf(k(0xFF9CC3DD), k(0xFF9CC3DD), k(0xFF9CC3DD), k(0xFF2B3A67), k(0xFF3E7C3A))
    private val tableCosts = intArrayOf(25, 40, 60, 80, 110, 140)

    // world rects
    private val counterRect = RectF(520f, 600f, 960f, 680f)
    private val dropZone = RectF(660f, 500f, 940f, 590f)
    private val cashZone = RectF(330f, 500f, 500f, 590f)
    private val binRect = RectF(535f, 510f, 605f, 575f)
    private val binZone = RectF(500f, 480f, 640f, 598f)
    private val moneyRect = RectF(250f, 740f, 410f, 860f)
    private val station = Station(
        RectF(590f, 190f, 930f, 330f),
        RectF(590f, 340f, 760f, 460f),
        RectF(780f, 340f, 930f, 460f)
    )

    // paints
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint()
    private val dashP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }
    private val path = Path()
    private val tmp = RectF()

    // view transform
    private var sc = 1f
    private var hudH = 0f
    private var camTop = 0f

    // persistent progress
    private val prefs = context.getSharedPreferences("pizzarush", Context.MODE_PRIVATE)
    private var bank = 0
    private var unlocked = 1
    private val bestStars = IntArray(3)
    private val staffSaved = IntArray(3)
    private val perks = IntArray(3)
    private var lastCollect = System.currentTimeMillis()

    // screens: 0 = menu, 1 = playing, 2 = intro (splash + loading)
    private var screen = 2
    private var introT = 0f

    // level state
    private val ovens = ArrayList<Oven>()
    private val pads = ArrayList<Pad>()
    private val tables = ArrayList<Table>()
    private val customers = ArrayList<Customer>()
    private val staffList = ArrayList<Staff>()
    private val popups = ArrayList<Popup>()
    private val sparks = ArrayList<Spark>()
    private var px = 480f
    private var py = 900f
    private var facing = 1f
    private var carriedPlain = 0
    private var carriedTop = 0
    private var carriedTrash = 0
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
    private var takeTimer = 0f
    private var cleanTimer = 0f
    private var binTimer = 0f
    private var levelTime = 0f
    private var completed = false
    private var completeTimer = 0f
    private var stars = 3
    private var lastReward = 0
    private var counterOpen = false
    private var doorOpen = false
    private var pileTaken = false
    private var pileAmount = 230
    private var cntPlain = 0
    private var cntTop = 0
    private var pizzasDelivered = 0

    // task banner
    private var taskTitle = ""
    private var taskCur = 0
    private var taskMax = 1
    private var taskIcon = 0
    private var taskTarget: RectF? = null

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
        ovens.add(Oven(RectF(70f, 190f, 280f, 330f), RectF(70f, 340f, 280f, 460f), false))
        ovens.add(Oven(RectF(330f, 190f, 540f, 330f), RectF(330f, 340f, 540f, 460f), false))
        station.unlocked = false
        station.queue = 0
        station.progress = 0f
        station.stock = 0

        tables.clear()
        val tx = floatArrayOf(190f, 440f)
        val ty = floatArrayOf(1120f, 1300f, 1480f)
        for (r in 0 until 3) {
            for (cI in 0 until 2) tables.add(Table(tx[cI], ty[r], cI))
        }

        pads.clear()
        pads.add(Pad(ovens[0].zone, "Pizza Oven", 12, 50, 1, 0, false))
        pads.add(Pad(RectF(counterRect), "Open Counter", 13, 100, 1, 0, false))
        for (i in tables.indices) {
            val t = tables[i]
            pads.add(Pad(RectF(t.cx - 80f, t.cy - 55f, t.cx + 80f, t.cy + 55f), "Table", 11, tableCosts[i], 1, i, i >= 2))
        }
        pads.add(Pad(ovens[1].zone, "2nd Oven", 3, 80, 1))
        pads.add(Pad(RectF(590f, 340f, 930f, 460f), "Toppings", 4, 150, 1))
        val cols = floatArrayOf(30f, 254f, 478f)
        fun addPad(row: Int, col: Int, title: String, kind: Int, cost: Int, maxL: Int) {
            val top = 1600f + row * 170f
            pads.add(Pad(RectF(cols[col], top, cols[col] + 210f, top + 140f), title, kind, cost, maxL))
        }
        addPad(0, 0, "Oven Speed", 0, 40, 3)
        addPad(0, 1, "Carry +3", 1, 50, 3)
        addPad(0, 2, "Run Speed", 2, 45, 3)
        addPad(1, 0, "Recipe +25%", 5, 70, 3)
        addPad(1, 1, "Hire Chef", 6, 120, 3)
        addPad(1, 2, "Hire Cashier", 7, 100, 1)
        addPad(2, 0, "Train Staff", 8, 90, 3)
        addPad(2, 1, "Topping Speed", 9, 70, 2)
        addPad(2, 2, "Hire Cleaner", 10, 90, 2)

        customers.clear()
        staffList.clear()
        popups.clear()
        sparks.clear()
        px = 480f
        py = 900f
        facing = 1f
        carriedPlain = 0
        carriedTop = 0
        carriedTrash = 0
        capacity = 4
        moveSpeed = 340f
        ovenInterval = 2.8f * (1f - 0.08f * perks[1])
        stationInterval = 2.0f
        recipeLevel = 0
        staffSkill = 0
        wallet = 0
        cashPile = 0
        earned = 0
        served = 0
        spawned = 0
        spawnTimer = 1f
        pickupTimer = 0f
        dropTimer = 0f
        stationTimer = 0f
        takeTimer = 0f
        cleanTimer = 0f
        binTimer = 0f
        levelTime = 0f
        completed = false
        completeTimer = 0f
        lastReward = 0
        counterOpen = false
        doorOpen = false
        pileTaken = false
        pileAmount = 230 + 60 * levelIndex + 40 * perks[0]
        cntPlain = 0
        cntTop = 0
        pizzasDelivered = 0
        camTop = 0f
        toast = "Take the money and build your restaurant!"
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
        if (screen == 2) {
            screen = 0
            return true
        }
        return false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        hudH = 146f * density
        sc = w / WW
        bgPaint.shader = LinearGradient(
            0f, 0f, w * 0.3f, h.toFloat(),
            intArrayOf(k(0xFF045E5C), k(0xFF3B9CF0), k(0xFF8E44E0), k(0xFF4A0A55)),
            floatArrayOf(0f, 0.42f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    // ---------------------------------------------------------------- update
    private fun carried(): Int = carriedPlain + carriedTop + carriedTrash

    private fun padActive(pad: Pad): Boolean {
        if (pad.gated && !counterOpen) return false
        if (pad.kind == 9 && !station.unlocked) return false
        return true
    }

    private fun frontCustomer(): Customer? {
        val cu = customers.firstOrNull { it.state == 0 }
        if (cu != null && abs(cu.y - queueY0) < 3f && abs(cu.x - queueX) < 3f) return cu
        return null
    }

    private fun update(dt: Float) {
        val pit = popups.iterator()
        while (pit.hasNext()) {
            val q = pit.next()
            q.t += dt
            q.y -= 70f * dt
            if (q.t > 1.1f) pit.remove()
        }
        val sit = sparks.iterator()
        while (sit.hasNext()) {
            val s = sit.next()
            s.life -= dt
            s.vy += 700f * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
            if (s.life <= 0f) sit.remove()
        }
        if (completed) {
            completeTimer += dt
            updateCustomers(dt)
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
            val ny = (py + my).coerceIn(350f, 2100f)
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

        // tutorial money pile
        if (!pileTaken && moneyRect.contains(px, py)) {
            pileTaken = true
            wallet += pileAmount
            popups.add(Popup(px, py - 120f, "+$" + pileAmount, k(0xFF2E9E3F)))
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

        // put pizzas on the counter
        dropTimer -= dt
        if (counterOpen && dropTimer <= 0f && cntPlain + cntTop < 8 &&
            (carriedPlain + carriedTop) > 0 && dropZone.contains(px, py)
        ) {
            if (carriedTop > 0) {
                carriedTop--
                cntTop++
            } else {
                carriedPlain--
                cntPlain++
            }
            pizzasDelivered++
            dropTimer = 0.15f
        }

        // collect cash from the register
        if (cashPile > 0 && cashZone.contains(px, py)) collectCash(px, py - 120f)

        // clean dirty tables
        cleanTimer -= dt
        if (cleanTimer <= 0f && carried() < capacity) {
            for (t in tables) {
                if (t.installed && t.state == 2 && !t.claimed && t.zone.contains(px, py)) {
                    if (t.tip > 0) {
                        wallet += t.tip
                        earned += t.tip
                        popups.add(Popup(t.cx, t.cy - 60f, "+$" + t.tip, k(0xFF2E9E3F)))
                        t.tip = 0
                    }
                    t.state = 0
                    carriedTrash++
                    cleanTimer = 0.2f
                    break
                }
            }
        }

        // throw trash away
        binTimer -= dt
        if (carriedTrash > 0 && binTimer <= 0f && binZone.contains(px, py)) {
            carriedTrash--
            binTimer = 0.12f
        }

        // pads (build + upgrades)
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
            when (s.role) {
                0 -> updateChef(s, dt)
                1 -> updateCashier(s, dt)
                else -> updateCleaner(s, dt)
            }
        }

        // customers take pizzas from the counter
        takeTimer -= dt
        val front = frontCustomer()
        if (front != null && takeTimer <= 0f) {
            var took = false
            if (front.recvTop < front.needTop && cntTop > 0) {
                cntTop--
                front.recvTop++
                took = true
            } else if (front.recvPlain < front.needPlain) {
                if (cntPlain > 0) {
                    cntPlain--
                    front.recvPlain++
                    took = true
                } else if (cntTop > 0) {
                    cntTop--
                    front.recvPlain++
                    took = true
                }
            }
            if (took) {
                takeTimer = 0.3f
                if (front.recvPlain >= front.needPlain && front.recvTop >= front.needTop) completeOrder(front)
            }
        }

        // spawn customers
        if (counterOpen) {
            spawnTimer -= dt
            val waiting = customers.count { it.state == 0 }
            if (spawnTimer <= 0f && waiting < 4 && served + waiting < cfg.goal) {
                val n = if (spawned < 2) 1 else 1 + Random.nextInt(cfg.maxOrder)
                var top = 0
                if (station.unlocked) {
                    for (i in 0 until n) {
                        if (Random.nextFloat() < cfg.toppedChance) top++
                    }
                }
                customers.add(Customer(queueX, 2450f, shirts[Random.nextInt(shirts.size)], n - top, top))
                spawned++
                spawnTimer = cfg.spawnMin + Random.nextFloat() * (cfg.spawnMax - cfg.spawnMin)
            }
        }
        updateCustomers(dt)
    }

    private fun completeOrder(cu: Customer) {
        served++
        val base = cu.needPlain * plainPrice() + cu.needTop * topPrice()
        cashPile += base
        cu.tip = (base * 0.3f).toInt()
        cu.heart = 1.6f
        popups.add(Popup(cu.x - 90f, cu.y - 120f, "+$" + base, k(0xFFFFB300)))
        cu.state = 1
        cu.idx = 0
        var ti = -1
        for (i in tables.indices) {
            if (tables[i].installed && tables[i].state == 0) {
                ti = i
                break
            }
        }
        if (ti >= 0) {
            val t = tables[ti]
            t.state = 1
            cu.table = ti
            cu.exiting = false
            cu.carry = cu.needPlain + cu.needTop
            cu.route = floatArrayOf(600f, 790f, 600f, t.gapY, t.chairX, t.gapY, t.chairX, t.cy)
        } else {
            cu.table = -1
            cu.exiting = true
            cu.carry = cu.needPlain + cu.needTop
            cu.tip = 0
            cu.route = floatArrayOf(790f, 790f, 790f, 2450f)
        }
        if (served >= cfg.goal) {
            completed = true
            completeTimer = 0f
            onLevelComplete()
        }
    }

    private fun finishEating(cu: Customer) {
        val t = tables[cu.table]
        t.state = 2
        t.tip = cu.tip
        cu.heart = 1.4f
        cu.carry = 0
        cu.exiting = true
        cu.state = 1
        cu.idx = 0
        cu.route = floatArrayOf(t.chairX, t.gapY, 790f, t.gapY, 790f, 2450f)
        cu.table = -1
    }

    private fun updateCustomers(dt: Float) {
        var qi = 0
        val cit = customers.iterator()
        while (cit.hasNext()) {
            val cu = cit.next()
            if (cu.heart > 0f) cu.heart -= dt
            when (cu.state) {
                0 -> {
                    val ty = queueY0 + qi * 80f
                    qi++
                    val dx = queueX - cu.x
                    val dy = ty - cu.y
                    val dist = sqrt(dx * dx + dy * dy)
                    val step = 300f * dt
                    if (dist <= step) {
                        cu.x = queueX
                        cu.y = ty
                    } else {
                        cu.x += dx / dist * step
                        cu.y += dy / dist * step
                    }
                }
                1 -> {
                    if (followCustomer(cu, dt)) {
                        if (cu.exiting) {
                            cit.remove()
                        } else {
                            cu.state = 2
                            cu.timer = 5f
                        }
                    }
                }
                else -> {
                    cu.timer -= dt
                    if (cu.timer <= 0f) finishEating(cu)
                }
            }
        }
    }

    private fun followCustomer(cu: Customer, dt: Float): Boolean {
        if (cu.idx >= cu.route.size / 2) return true
        val tx = cu.route[cu.idx * 2]
        val ty = cu.route[cu.idx * 2 + 1]
        val dx = tx - cu.x
        val dy = ty - cu.y
        val dist = sqrt(dx * dx + dy * dy)
        val step = 290f * dt
        if (dist <= step) {
            cu.x = tx
            cu.y = ty
            cu.idx++
        } else {
            cu.x += dx / dist * step
            cu.y += dy / dist * step
            if (abs(dx) > 1f) cu.face = if (dx > 0f) 1f else -1f
        }
        return cu.idx >= cu.route.size / 2
    }

    private fun collectCash(x: Float, y: Float) {
        wallet += cashPile
        earned += cashPile
        popups.add(Popup(x, y, "+$" + cashPile, k(0xFF2E9E3F)))
        cashPile = 0
    }

    private fun onLevelComplete() {
        collectIdle()
        stars = if (levelTime < 60f + cfg.goal * 12f) 3 else if (levelTime < 90f + cfg.goal * 20f) 2 else 1
        val i = levelIndex
        if (stars > bestStars[i]) bestStars[i] = stars
        if (staffList.size > staffSaved[i]) staffSaved[i] = staffList.size
        if (i + 1 < levels.size && unlocked < i + 2) unlocked = i + 2
        lastReward = 40 * (i + 1) * stars
        bank += lastReward
        saveNow()
    }

    private fun applyUpgrade(pad: Pad) {
        toast = if (pad.kind == 11) "New table installed" else "Upgraded: " + pad.title
        toastT = 1.8f
        when (pad.kind) {
            0 -> ovenInterval *= 0.75f
            1 -> capacity += 3
            2 -> moveSpeed += 60f
            3 -> ovens[1].unlocked = true
            4 -> station.unlocked = true
            5 -> recipeLevel++
            6 -> staffList.add(Staff(0, 800f, 545f))
            7 -> staffList.add(Staff(1, 380f, 620f))
            8 -> staffSkill++
            9 -> stationInterval *= 0.75f
            10 -> staffList.add(Staff(2, 470f, 625f))
            11 -> installTable(pad.tag)
            12 -> ovens[0].unlocked = true
            13 -> {
                counterOpen = true
                spawnTimer = 1.5f
            }
        }
    }

    private fun installTable(i: Int) {
        tables[i].installed = true
        if (!doorOpen) {
            doorOpen = true
            toast = "The door is open!"
            val cols = intArrayOf(k(0xFFFFEB3B), k(0xFF00E5FF), k(0xFFFF4081), k(0xFF76FF03), k(0xFFE040FB))
            for (n in 0 until 45) {
                val vx = (Random.nextFloat() - 0.5f) * 700f
                val vy = -200f - Random.nextFloat() * 600f
                sparks.add(Spark(820f, 2120f, vx, vy, cols[Random.nextInt(cols.size)]))
            }
        }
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
        when (s.state) {
            0 -> {
                if (counterOpen && cntPlain + cntTop < 5) {
                    var best = -1
                    for (i in ovens.indices) {
                        val o = ovens[i]
                        if (o.unlocked && o.stock > 0 && (best < 0 || o.stock > ovens[best].stock)) best = i
                    }
                    if (best >= 0) {
                        s.ovenIdx = best
                        val zx = ovens[best].zone.centerX()
                        startRoute(s, floatArrayOf(800f, 485f, zx, 485f, zx, 400f))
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
                        val zx = o.zone.centerX()
                        startRoute(s, floatArrayOf(zx, 485f, 800f, 485f, 800f, 545f))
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
                if (s.cargo > 0 && s.timer <= 0f && cntPlain + cntTop < 8) {
                    s.cargo--
                    cntPlain++
                    pizzasDelivered++
                    s.timer = 0.25f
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

    private fun updateCleaner(s: Staff, dt: Float) {
        when (s.state) {
            0 -> {
                var idx = -1
                for (i in tables.indices) {
                    val t = tables[i]
                    if (t.installed && t.state == 2 && !t.claimed) {
                        idx = i
                        break
                    }
                }
                if (idx >= 0) {
                    val t = tables[idx]
                    t.claimed = true
                    s.tableIdx = idx
                    startRoute(s, floatArrayOf(470f, 790f, 600f, 790f, 600f, t.gapY, t.chairX, t.gapY, t.chairX, t.cy))
                    s.state = 1
                }
            }
            1 -> {
                if (followRoute(s, dt)) {
                    val t = tables[s.tableIdx]
                    if (t.tip > 0) {
                        wallet += t.tip
                        earned += t.tip
                        popups.add(Popup(t.cx, t.cy - 60f, "+$" + t.tip, k(0xFF2E9E3F)))
                        t.tip = 0
                    }
                    t.state = 0
                    t.claimed = false
                    s.cargo = 1
                    startRoute(s, floatArrayOf(t.chairX, t.gapY, 600f, t.gapY, 600f, 790f, 470f, 790f, 470f, 625f))
                    s.state = 2
                }
            }
            2 -> {
                if (followRoute(s, dt)) {
                    s.cargo = 0
                    s.state = 0
                }
            }
        }
    }

    // --------------------------------------------------------------- helpers
    private fun hitsSolid(x: Float, y: Float): Boolean {
        for (o in ovens) {
            if (o.unlocked && hitsRect(x, y, o.rect)) return true
        }
        if (station.unlocked && hitsRect(x, y, station.rect)) return true
        if (counterOpen && hitsRect(x, y, counterRect)) return true
        if (hitsRect(x, y, binRect)) return true
        for (t in tables) {
            if (t.installed && hitsRect(x, y, t.rect)) return true
        }
        return false
    }

    private fun hitsRect(x: Float, y: Float, r: RectF): Boolean {
        val cx = x.coerceIn(r.left, r.right)
        val cy = y.coerceIn(r.top, r.bottom)
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy < 28f * 28f
    }

    private fun bestOvenZone(): RectF? {
        var best: Oven? = null
        for (o in ovens) {
            if (o.unlocked && (best == null || o.stock > best.stock)) best = o
        }
        return best?.zone
    }

    private fun setTask(title: String, cur: Int, max: Int, icon: Int, target: RectF?) {
        taskTitle = title
        taskCur = cur
        taskMax = max
        taskIcon = icon
        taskTarget = target
    }

    private fun computeTask() {
        if (!pileTaken) {
            setTask("Earning money", 0, 1, 0, moneyRect)
            return
        }
        val installed = tables.count { it.installed }
        if (installed < 2) {
            var tp: RectF? = null
            for (pd in pads) {
                if (pd.kind == 11 && pd.level == 0) {
                    tp = pd.rect
                    break
                }
            }
            setTask("Install a table", installed, 2, 1, tp)
            return
        }
        if (!ovens[0].unlocked) {
            setTask("Install a pizza machine", 0, 1, 2, ovens[0].zone)
            return
        }
        if (!counterOpen) {
            setTask("Open the counter", 0, 1, 3, counterRect)
            return
        }
        if (pizzasDelivered < 2) {
            val tgt = if (carriedPlain + carriedTop > 0) dropZone else bestOvenZone()
            setTask("Move to pizza counter", pizzasDelivered, 2, 4, tgt)
            return
        }
        if (served < cfg.goal) {
            var tgt: RectF? = null
            if (carriedPlain + carriedTop > 0 && cntPlain + cntTop < 8) {
                tgt = dropZone
            } else if (cashPile > 0) {
                tgt = cashZone
            } else if (carriedTrash > 0) {
                tgt = binZone
            } else {
                for (t in tables) {
                    if (tgt == null && t.installed && t.state == 2 && !t.claimed && carried() < capacity) tgt = t.zone
                }
                if (tgt == null && carried() < capacity) tgt = bestOvenZone()
            }
            setTask("Serve customers", served, cfg.goal, 5, tgt)
            return
        }
        setTask("Level complete!", cfg.goal, cfg.goal, 5, null)
    }

    // ----------------------------------------------------------------- input
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (screen == 2) {
            if (e.actionMasked == MotionEvent.ACTION_UP) screen = 0
            return true
        }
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

        if (screen == 2) {
            introT += dt
            if (introT >= 5.4f) screen = 0
            drawIntro(canvas)
        } else if (screen == 0) {
            drawMenu(canvas)
        } else {
            update(dt)
            computeTask()
            val viewH = (height - hudH) / sc
            val target = (py - viewH * 0.5f).coerceIn(0f, max(0f, WH - viewH))
            camTop += (target - camTop) * min(1f, dt * 6f)
            canvas.drawColor(cfg.grass)
            canvas.save()
            canvas.translate(0f, hudH - camTop * sc)
            canvas.scale(sc, sc)
            drawWorld(canvas)
            canvas.restore()
            drawHud(canvas)
            drawCompass(canvas)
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

    private fun fade(color: Int, a: Float): Int {
        val al = ((color ushr 24) * a.coerceIn(0f, 1f)).toInt()
        return (color and 0x00FFFFFF) or (al shl 24)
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

    private fun drawWorld(c: Canvas) {
        for (tx in floatArrayOf(60f, 250f, 470f, 700f, 930f)) drawTree(c, tx, 40f)

        // plaza + road
        p.style = Paint.Style.FILL
        p.color = k(0xFFA7CFC7)
        c.drawRect(-3000f, 2150f, 4000f, 2500f, p)
        p.color = k(0xFFDCD2CC)
        c.drawRect(-3000f, 2360f, 4000f, 2372f, p)
        p.color = k(0xFF3A3638)
        c.drawRect(-3000f, 2372f, 4000f, 2500f, p)

        // shop floor
        for (j in 0 until 25) {
            val y0 = 150f + j * 80f
            val dining = y0 >= 700f
            for (i in 0 until 12) {
                p.style = Paint.Style.FILL
                p.color = if ((i + j) % 2 == 0) {
                    if (dining) cfg.diningA else cfg.floorA
                } else {
                    if (dining) cfg.diningB else cfg.floorB
                }
                c.drawRect(20f + i * 80f, y0, 20f + (i + 1) * 80f, y0 + 80f, p)
            }
        }
        // back wall with windows
        p.style = Paint.Style.FILL
        p.color = k(0xFFE7EDF2)
        c.drawRect(20f, 150f, 980f, 190f, p)
        for (wx in floatArrayOf(110f, 400f, 690f)) {
            rr(c, wx, 158f, wx + 150f, 186f, 6f, k(0xFF2F63D6))
            rr(c, wx + 6f, 162f, wx + 144f, 182f, 4f, k(0xFF9ED58A))
        }
        // wall trim
        p.style = Paint.Style.STROKE
        p.strokeWidth = 14f
        p.color = k(0xFF2F63D6)
        c.drawRect(20f, 150f, 980f, 2150f, p)

        drawDoor(c)

        // tutorial money pile
        if (!pileTaken) {
            for (i in 0 until 8) {
                val by = moneyRect.bottom - 12f - i * 10f
                rr(c, moneyRect.left + 10f, by - 34f, moneyRect.right - 10f, by, 8f, k(0xFF43A047))
                rr(c, moneyRect.left + 26f, by - 26f, moneyRect.right - 26f, by - 8f, 5f, k(0xFF76D275))
            }
            text(c, "$" + pileAmount, moneyRect.centerX(), moneyRect.top - 8f, 40f, k(0xFF1B5E20))
        }

        // cash register zone
        rr(c, cashZone.left, cashZone.top, cashZone.right, cashZone.bottom, 18f, k(0x5566BB6A))
        dashP.color = k(0xFF2E9E3F)
        c.drawRoundRect(cashZone, 18f, 18f, dashP)
        if (cashPile <= 0) {
            text(c, "$", cashZone.centerX(), cashZone.centerY() + 22f, 70f, k(0x882E9E3F))
        } else {
            val n = min(10, 1 + cashPile / 10)
            for (i in 0 until n) {
                val by = cashZone.bottom - 24f - i * 6f
                rr(c, cashZone.centerX() - 45f, by - 24f, cashZone.centerX() + 45f, by, 6f, k(0xFF43A047))
                rr(c, cashZone.centerX() - 30f, by - 18f, cashZone.centerX() + 30f, by - 6f, 4f, k(0xFF66BB6A))
            }
            text(c, "$" + cashPile, cashZone.centerX(), cashZone.top + 24f, 28f, k(0xFF1B5E20))
        }

        // trash bin
        rr(c, binRect.left, binRect.top + 14f, binRect.right, binRect.bottom, 8f, k(0xFF2F63D6))
        rr(c, binRect.left - 6f, binRect.top, binRect.right + 6f, binRect.top + 24f, 8f, k(0xFFE53935))
        text(c, "TRASH", binRect.centerX(), binRect.top + 18f, 16f, k(0xFFFFFFFF))
        dashP.color = k(0xFF1E88E5)
        c.drawRoundRect(binZone, 18f, 18f, dashP)

        // counter (after it is opened)
        if (counterOpen) drawCounter(c)

        // ovens + pickup zones
        for (o in ovens) {
            if (!o.unlocked) continue
            drawOven(c, o)
            rr(c, o.zone.left, o.zone.top, o.zone.right, o.zone.bottom, 18f, k(0x55FFB74D))
            dashP.color = k(0xFFFF9800)
            c.drawRoundRect(o.zone, 18f, 18f, dashP)
            for (i in 0 until o.stock) {
                val gx = o.zone.left + 32f + (i % 5) * 39f
                val gy = o.zone.top + 40f + (i / 5) * 46f
                drawPizza(c, gx, gy, 17f, false)
            }
        }
        if (station.unlocked) drawStation(c)

        // pads
        for (pad in pads) drawPad(c, pad)

        // tables
        for (t in tables) {
            if (t.installed) drawTable(c, t)
        }

        // customers + staff
        for (cu in customers) drawCustomer(c, cu)
        for (s in staffList) {
            when (s.role) {
                0 -> drawPerson(c, s.x, s.y, s.facing, k(0xFFFFFFFF), k(0xFFF5F5F5), k(0xFFFFCF9E), s.cargo, 0, 0, false)
                1 -> drawPerson(c, s.x, s.y, s.facing, k(0xFF43A047), k(0xFF2E7D32), k(0xFFFFCF9E), 0, 0, 0, false)
                else -> drawPerson(c, s.x, s.y, s.facing, k(0xFF7E57C2), k(0xFF5E35B1), k(0xFFFFCF9E), 0, 0, s.cargo, false)
            }
        }

        drawGuide(c)
        drawPerson(
            c, px, py, facing, k(0xFF3D7BEA), k(0xFFE53935), k(0xFFFFCF9E),
            carriedPlain, carriedTop, carriedTrash, carried() >= capacity
        )

        // popups + confetti
        for (q in popups) {
            val a = ((1f - q.t / 1.1f).coerceIn(0f, 1f) * 255f).toInt()
            text(c, q.text, q.x, q.y, 44f, (q.color and 0x00FFFFFF) or (a shl 24))
        }
        for (s in sparks) {
            p.style = Paint.Style.FILL
            p.color = s.color
            c.drawRect(s.x - 6f, s.y - 4f, s.x + 6f, s.y + 4f, p)
        }
    }

    private fun drawDoor(c: Canvas) {
        p.style = Paint.Style.FILL
        p.color = k(0xFFA7CFC7)
        c.drawRect(742f, 2140f, 898f, 2160f, p)
        rr(c, 728f, 2110f, 748f, 2170f, 6f, k(0xFF2F63D6))
        rr(c, 892f, 2110f, 912f, 2170f, 6f, k(0xFF2F63D6))
        for (i in 0 until 8) {
            p.style = Paint.Style.FILL
            p.color = if (i % 2 == 0) k(0xFFE53935) else k(0xFFFFFFFF)
            c.drawRect(740f + i * 20f, 2170f, 760f + i * 20f, 2205f, p)
        }
        text(c, if (doorOpen) "OPEN" else "CLOSED", 820f, 2250f, 30f, if (doorOpen) k(0xFF2E7D32) else k(0xFF757575))
        for (bx in floatArrayOf(690f, 950f)) {
            rr(c, bx - 10f, 2190f, bx + 10f, 2240f, 8f, k(0xFF2B2F42))
            rr(c, bx - 10f, 2205f, bx + 10f, 2213f, 2f, k(0xFFFFA000))
        }
    }

    private fun drawCounter(c: Canvas) {
        rr(c, counterRect.left, counterRect.top, counterRect.right, counterRect.bottom, 14f, k(0xFFB0B8C4))
        rr(c, counterRect.left, counterRect.top, counterRect.right, counterRect.bottom - 14f, 14f, k(0xFFE8472F))
        // register
        rr(c, counterRect.left + 14f, counterRect.top + 10f, counterRect.left + 80f, counterRect.top + 56f, 8f, k(0xFF2F63D6))
        rr(c, counterRect.left + 24f, counterRect.top + 4f, counterRect.left + 70f, counterRect.top + 30f, 5f, k(0xFF212121))
        // pizzas waiting on the counter
        val n = cntPlain + cntTop
        for (i in 0 until n) {
            drawPizza(c, counterRect.left + 110f + i * 44f, counterRect.top + 38f, 18f, i < cntTop)
        }
    }

    private fun drawOven(c: Canvas, o: Oven) {
        val r = o.rect
        rr(c, r.left, r.top, r.right, r.bottom, 22f, k(0xFF5B5F6B))
        rr(c, r.left + 10f, r.top + 10f, r.right - 10f, r.top + 50f, 14f, k(0xFFE8472F))
        val glow = if (o.stock < ovenMax) k(0xFFFFA63D) else k(0xFF8A8F99)
        rr(c, r.left + 30f, r.top + 62f, r.right - 30f, r.bottom - 14f, 16f, glow)
        if (o.stock < ovenMax) drawPizza(c, r.centerX(), r.top + 100f, 8f + 22f * o.progress, false)
        rr(c, r.left + 20f, r.bottom + 6f, r.right - 20f, r.bottom + 20f, 8f, k(0xFF37393F))
        if (o.progress > 0.02f) {
            rr(c, r.left + 20f, r.bottom + 6f, r.left + 20f + (r.width() - 40f) * o.progress, r.bottom + 20f, 8f, k(0xFF66BB6A))
        }
    }

    private fun drawStation(c: Canvas) {
        val s = station
        val r = s.rect
        rr(c, r.left, r.top, r.right, r.bottom, 22f, k(0xFF8D6E63))
        rr(c, r.left + 10f, r.top + 10f, r.right - 10f, r.top + 50f, 14f, k(0xFFA1887F))
        text(c, "TOPPINGS", r.centerX(), r.top + 40f, 26f, k(0xFFFFFFFF))
        val bx = floatArrayOf(r.left + 70f, r.centerX(), r.right - 70f)
        val bc = intArrayOf(k(0xFFC0392B), k(0xFFF1E6D6), k(0xFF3E9B4F))
        for (i in 0 until 3) {
            circle(c, bx[i], r.top + 100f, 30f, k(0xFF5D4037))
            circle(c, bx[i], r.top + 100f, 22f, bc[i])
        }
        rr(c, r.left + 20f, r.bottom + 6f, r.right - 20f, r.bottom + 20f, 8f, k(0xFF37393F))
        if (s.progress > 0.02f) {
            rr(c, r.left + 20f, r.bottom + 6f, r.left + 20f + (r.width() - 40f) * s.progress, r.bottom + 20f, 8f, k(0xFF66BB6A))
        }
        val z = s.inZone
        rr(c, z.left, z.top, z.right, z.bottom, 18f, k(0x5590CAF9))
        dashP.color = k(0xFF1E88E5)
        c.drawRoundRect(z, 18f, 18f, dashP)
        drawPizza(c, z.left + 42f, z.centerY(), 24f, false)
        text(c, "x" + s.queue, z.centerX() + 34f, z.centerY() + 12f, 36f, k(0xFF0D47A1))
        val o = s.outZone
        rr(c, o.left, o.top, o.right, o.bottom, 18f, k(0x55FFB74D))
        dashP.color = k(0xFFFF9800)
        c.drawRoundRect(o, 18f, 18f, dashP)
        for (i in 0 until s.stock) {
            drawPizza(c, o.left + 26f + (i % 4) * 33f, o.top + 36f + (i / 4) * 48f, 14f, true)
        }
    }

    private fun drawTable(c: Canvas, t: Table) {
        // chairs
        for (sx in floatArrayOf(t.cx - 85f, t.cx + 85f)) {
            rr(c, sx - 18f, t.cy - 24f, sx + 18f, t.cy + 24f, 6f, k(0xFF2B2F42))
            rr(c, sx - 12f, t.cy - 18f, sx + 12f, t.cy + 18f, 5f, k(0xFF3F80F0))
        }
        // table
        rr(c, t.rect.left, t.rect.top + 8f, t.rect.right, t.rect.bottom + 8f, 14f, k(0x44000000))
        rr(c, t.rect.left, t.rect.top, t.rect.right, t.rect.bottom, 14f, k(0xFFFF5A36))
        if (t.state == 1) {
            drawPizza(c, t.cx, t.cy, 22f, false)
        } else if (t.state == 2) {
            circle(c, t.cx - 16f, t.cy - 6f, 13f, k(0xFFF2F2F2))
            circle(c, t.cx + 4f, t.cy + 8f, 11f, k(0xFFE0E0E0))
            if (t.tip > 0) {
                rr(c, t.cx + 8f, t.cy - 24f, t.cx + 46f, t.cy - 6f, 4f, k(0xFF43A047))
                text(c, "$", t.cx + 27f, t.cy - 8f, 16f, k(0xFFFFFFFF))
            }
        }
    }

    private fun drawPad(c: Canvas, pad: Pad) {
        if (!padActive(pad)) return
        val r = pad.rect
        if (pad.level >= pad.maxLevel) {
            if (pad.kind == 3 || pad.kind == 4 || pad.kind >= 11) return
            rr(c, r.left, r.top, r.right, r.bottom, 20f, k(0x66FFFFFF))
            text(c, pad.title, r.centerX(), r.top + 40f, 26f, k(0xFF6D6D6D))
            text(c, "MAX", r.centerX(), r.centerY() + 22f, 46f, k(0xFF43A047))
            return
        }
        val cost = pad.cost()
        val orange = k(0xFFF5B877)
        rr(c, r.left, r.top, r.right, r.bottom, 20f, orange)
        val frac = pad.paid.toFloat() / cost
        if (frac > 0f) {
            p.style = Paint.Style.FILL
            p.color = k(0x8844C767)
            val h = r.height() - 8f
            c.drawRect(r.left + 4f, r.bottom - 4f - h * frac, r.right - 4f, r.bottom - 4f, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = 6f
        p.color = k(0xFFFFFFFF)
        c.drawRoundRect(r, 20f, 20f, p)
        if (r.height() < 100f) {
            text(c, pad.title + "   $" + (cost - pad.paid), r.centerX(), r.centerY() + 12f, 34f, k(0xFFFFFFFF))
            return
        }
        text(c, pad.title, r.centerX(), r.top + 36f, 26f, k(0xFFFFFFFF))
        text(c, "$" + (cost - pad.paid), r.centerX(), r.centerY() + 22f, 48f, k(0xFFFFFFFF))
        if (pad.maxLevel > 1) {
            for (i in 0 until pad.maxLevel) {
                val dx = r.centerX() + (i - (pad.maxLevel - 1) / 2f) * 34f
                circle(c, dx, r.bottom - 20f, 9f, if (i < pad.level) k(0xFF43A047) else k(0xFFFFFFFF))
            }
        }
    }

    private fun drawCustomer(c: Canvas, cu: Customer) {
        var cx = cu.x
        var cy = cu.y
        var face = cu.face
        if (cu.state == 2 && cu.table >= 0) {
            val t = tables[cu.table]
            cx = t.chairX
            cy = t.cy + 10f
            face = if (t.col == 0) 1f else -1f
        }
        drawPerson(c, cx, cy, face, cu.shirt, 0, k(0xFFA9CCE3), cu.carry, 0, 0, false)
        if (cu.heart > 0f) {
            val hy = cy - 140f
            circle(c, cx - 9f, hy, 12f, k(0xFFE53935))
            circle(c, cx + 9f, hy, 12f, k(0xFFE53935))
            path.reset()
            path.moveTo(cx - 20f, hy + 4f)
            path.lineTo(cx + 20f, hy + 4f)
            path.lineTo(cx, hy + 28f)
            path.close()
            p.style = Paint.Style.FILL
            p.color = k(0xFFE53935)
            c.drawPath(path, p)
        }
        val rp = cu.needPlain - cu.recvPlain
        val rt = cu.needTop - cu.recvTop
        if (cu.state == 0 && (rp > 0 || rt > 0)) {
            val both = rp > 0 && rt > 0
            val half = if (both) 85f else 52f
            val bx = cu.x - 110f
            val by = cu.y - 40f
            rr(c, bx - half, by - 30f, bx + half, by + 30f, 18f, k(0xFFFFFFFF))
            path.reset()
            path.moveTo(bx + half - 2f, by - 10f)
            path.lineTo(bx + half - 2f, by + 10f)
            path.lineTo(bx + half + 14f, by)
            path.close()
            p.style = Paint.Style.FILL
            p.color = k(0xFFFFFFFF)
            c.drawPath(path, p)
            if (both) {
                drawPizza(c, bx - half + 30f, by, 18f, false)
                text(c, "x" + rp, bx - half + 62f, by + 12f, 32f, k(0xFF3E2723))
                drawPizza(c, bx + 18f, by, 18f, true)
                text(c, "x" + rt, bx + 52f, by + 12f, 32f, k(0xFF3E2723))
            } else if (rp > 0) {
                drawPizza(c, bx - 20f, by, 20f, false)
                text(c, "x" + rp, bx + 22f, by + 13f, 36f, k(0xFF3E2723))
            } else {
                drawPizza(c, bx - 20f, by, 20f, true)
                text(c, "x" + rt, bx + 22f, by + 13f, 36f, k(0xFF3E2723))
            }
        }
    }

    private fun drawPerson(
        c: Canvas, x: Float, y: Float, face: Float, shirt: Int, hat: Int, skin: Int,
        plain: Int, top: Int, trash: Int, maxLabel: Boolean
    ) {
        p.style = Paint.Style.FILL
        p.color = k(0x33000000)
        c.drawOval(x - 30f, y + 6f, x + 30f, y + 26f, p)
        val pants = k(0xFF2B3A67)
        rr(c, x - 20f, y - 4f, x - 4f, y + 20f, 6f, pants)
        rr(c, x + 4f, y - 4f, x + 20f, y + 20f, 6f, pants)
        rr(c, x - 26f, y - 46f, x + 26f, y + 4f, 16f, shirt)
        rr(c, x - 14f, y - 30f, x + 14f, y + 4f, 8f, k(0x33FFFFFF))
        circle(c, x, y - 62f, 22f, skin)
        p.style = Paint.Style.FILL
        p.color = hat
        tmp.set(x - 24f, y - 88f, x + 24f, y - 40f)
        c.drawArc(tmp, 180f, 180f, true, p)
        val bl = if (face > 0f) x + 2f else x - 32f
        rr(c, bl, y - 68f, bl + 30f, y - 60f, 4f, hat)
        val ex = x + face * 8f
        circle(c, ex - 5f, y - 56f, 2.8f, k(0xFF3E2723))
        circle(c, ex + 7f, y - 56f, 2.8f, k(0xFF3E2723))
        val total = plain + top + trash
        for (i in 0 until total) {
            val bottom = y - 92f - i * 15f
            if (i < plain + top) {
                rr(c, x - 30f, bottom - 14f, x + 30f, bottom, 5f, if (i % 2 == 0) k(0xFFF1E4C8) else k(0xFFE3CDA0))
                rr(c, x - 30f, bottom - 14f, x + 30f, bottom - 10f, 3f, if (i >= plain) k(0xFF43A047) else k(0xFFE53935))
            } else {
                circle(c, x, bottom - 9f, 15f, k(0xFFEDEDED))
                circle(c, x + 5f, bottom - 12f, 6f, k(0xFFBDBDBD))
            }
        }
        if (maxLabel) {
            text(c, "MAX", x, y - 92f - total * 15f - 10f, 30f, k(0xFFFF6A00))
        }
    }

    private fun drawGuide(c: Canvas) {
        if (completed) return
        val t = taskTarget ?: return
        val tx = t.centerX()
        val ty = t.centerY()
        val dx = tx - px
        val dy = ty - py
        val dist = sqrt(dx * dx + dy * dy)
        if (dist > 220f) {
            val ux = dx / dist
            val uy = dy / dist
            val n = min(7, ((dist - 140f) / 80f).toInt())
            for (i in 0 until n) {
                val off = 90f + i * 80f + (time * 60f) % 80f
                if (off > dist - 90f) continue
                val ax = px + ux * off
                val ay = py + uy * off
                path.reset()
                path.moveTo(ax + ux * 26f, ay + uy * 26f)
                path.lineTo(ax - ux * 14f - uy * 24f, ay - uy * 14f + ux * 24f)
                path.lineTo(ax - ux * 2f, ay - uy * 2f)
                path.lineTo(ax - ux * 14f + uy * 24f, ay - uy * 14f - ux * 24f)
                path.close()
                p.style = Paint.Style.FILL
                p.color = k(0xAA3DDC6B)
                c.drawPath(path, p)
            }
        }
        val by = t.top - 14f - abs(sin(time * 5f)) * 18f
        path.reset()
        path.moveTo(tx - 24f, by - 44f)
        path.lineTo(tx + 24f, by - 44f)
        path.lineTo(tx, by)
        path.close()
        p.style = Paint.Style.FILL
        p.color = k(0xFFFF7FC0)
        c.drawPath(path, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 5f
        p.color = k(0xFF3E2723)
        c.drawPath(path, p)
    }

    // ------------------------------------------------------------------- hud
    private fun drawHud(c: Canvas) {
        val d = density
        val w = width.toFloat()
        val top = 30f * d

        // blue band
        p.style = Paint.Style.FILL
        p.color = k(0xCC3E6EB4)
        c.drawRect(0f, 0f, w, hudH, p)
        p.color = k(0xFF2C4F8A)
        c.drawRect(0f, hudH - 3f * d, w, hudH, p)

        // level star + progress
        val bl = 14f * d + 30f * d
        val br = bl + 150f * d
        rr(c, bl, top + 8f * d, br, top + 38f * d, 15f * d, k(0xFF455A64))
        val f = (served.toFloat() / cfg.goal).coerceIn(0f, 1f)
        if (f > 0f) rr(c, bl, top + 8f * d, bl + (br - bl) * f, top + 38f * d, 15f * d, k(0xFF43B02A))
        text(c, served.toString() + "/" + cfg.goal, (bl + br) / 2f, top + 29f * d, 15f * d, k(0xFFFFFFFF))
        drawStar(c, 14f * d + 24f * d, top + 24f * d, 26f * d, k(0xFFFFC107))
        text(c, cfg.number.toString(), 14f * d + 24f * d, top + 33f * d, 22f * d, k(0xFFFFFFFF))

        // money
        val mr = w - 14f * d
        rr(c, mr - 86f * d, top + 30f * d, mr, top + 52f * d, 11f * d, k(0xFFEAF1F7))
        text(c, wallet.toString(), mr - 43f * d, top + 47f * d, 15f * d, k(0xFF1A237E))
        rr(c, mr - 58f * d, top - 4f * d, mr - 14f * d, top + 26f * d, 5f * d, k(0xFF2E9E3F))
        rr(c, mr - 52f * d, top + 1f * d, mr - 20f * d, top + 21f * d, 4f * d, k(0xFF66D26B))
        text(c, "$", mr - 36f * d, top + 18f * d, 17f * d, k(0xFF1B5E20))

        // menu button
        menuBtn.set(14f * d, top + 58f * d, 54f * d, top + 98f * d)
        rr(c, menuBtn.left, menuBtn.top, menuBtn.right, menuBtn.bottom, 10f * d, k(0xFFFFFFFF))
        for (i in 0 until 3) {
            rr(c, menuBtn.left + 7f * d, menuBtn.top + (8f + i * 11f) * d, menuBtn.right - 7f * d,
                menuBtn.top + (14f + i * 11f) * d, 3f * d, k(0xFF1565C0))
        }

        // task banner
        val bw = min(250f * d, w - 2f * 68f * d)
        val bx = (w - bw) / 2f
        val bt = top + 56f * d
        val bb = bt + 54f * d
        rr(c, bx, bt, bx + bw, bb, 27f * d, k(0xFFE9EEF5))
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f * d
        p.color = k(0xFF3E6EB4)
        c.drawRoundRect(bx, bt, bx + bw, bb, 27f * d, 27f * d, p)
        val icx = bx + 32f * d
        val icy = (bt + bb) / 2f
        circle(c, icx, icy, 22f * d, k(0xFFB6C6EE))
        drawTaskIcon(c, icx, icy, d)
        circle(c, icx + 16f * d, icy + 16f * d, 8f * d, k(0xFF2E9E3F))
        val tl = bx + 62f * d
        val tr = bx + bw - 14f * d
        p.textSize = 14f * d
        p.typeface = Typeface.DEFAULT_BOLD
        val full = p.measureText(taskTitle)
        if (full <= tr - tl) {
            text(c, taskTitle, (tl + tr) / 2f, bt + 24f * d, 14f * d, k(0xFF1F4FA8))
        } else {
            val sp = taskTitle.lastIndexOf(' ', taskTitle.length * 2 / 3)
            if (sp > 0) {
                text(c, taskTitle.substring(0, sp), (tl + tr) / 2f, bt + 17f * d, 13f * d, k(0xFF1F4FA8))
                text(c, taskTitle.substring(sp + 1), (tl + tr) / 2f, bt + 31f * d, 13f * d, k(0xFF1F4FA8))
            } else {
                text(c, taskTitle, (tl + tr) / 2f, bt + 24f * d, 12f * d, k(0xFF1F4FA8))
            }
        }
        rr(c, tl, bt + 35f * d, tr, bt + 49f * d, 7f * d, k(0xFF455A64))
        val tf = (taskCur.toFloat() / taskMax).coerceIn(0f, 1f)
        if (tf > 0f) rr(c, tl, bt + 35f * d, tl + (tr - tl) * tf, bt + 49f * d, 7f * d, k(0xFF2FC21E))
        text(c, taskCur.toString() + "/" + taskMax, (tl + tr) / 2f, bt + 46f * d, 11f * d, k(0xFFFFFFFF))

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

    private fun drawTaskIcon(c: Canvas, x: Float, y: Float, d: Float) {
        when (taskIcon) {
            0 -> {
                rr(c, x - 13f * d, y - 8f * d, x + 13f * d, y + 8f * d, 3f * d, k(0xFF2E9E3F))
                circle(c, x, y, 5f * d, k(0xFFA5D6A7))
            }
            1 -> {
                rr(c, x - 10f * d, y - 7f * d, x + 10f * d, y + 7f * d, 3f * d, k(0xFFFF5A36))
                rr(c, x - 16f * d, y - 3f * d, x - 11f * d, y + 6f * d, 2f * d, k(0xFF2B2F42))
                rr(c, x + 11f * d, y - 3f * d, x + 16f * d, y + 6f * d, 2f * d, k(0xFF2B2F42))
            }
            2 -> {
                rr(c, x - 12f * d, y - 4f * d, x + 12f * d, y + 11f * d, 3f * d, k(0xFF5B5F6B))
                rr(c, x - 12f * d, y - 12f * d, x + 12f * d, y - 2f * d, 5f * d, k(0xFFE8472F))
            }
            3 -> {
                rr(c, x - 14f * d, y - 4f * d, x + 14f * d, y + 9f * d, 3f * d, k(0xFFE8472F))
                rr(c, x - 8f * d, y - 12f * d, x + 2f * d, y - 3f * d, 2f * d, k(0xFF212121))
            }
            4 -> drawPizza(c, x, y, 12f * d, false)
            else -> {
                circle(c, x, y - 6f * d, 6f * d, k(0xFF9CC3DD))
                rr(c, x - 8f * d, y, x + 8f * d, y + 12f * d, 4f * d, k(0xFF9CC3DD))
            }
        }
    }

    private fun drawCompass(c: Canvas) {
        val t = taskTarget ?: return
        if (completed) return
        val d = density
        val cx = width - 48f * d
        val cy = height - 90f * d
        circle(c, cx, cy, 30f * d, k(0xFF2F8FE8))
        circle(c, cx, cy, 25f * d, k(0xFFFFFFFF))
        val ang = atan2(t.centerY() - py, t.centerX() - px)
        val half = 1.5708f
        val r1 = 20f * d
        val r2 = 6f * d
        path.reset()
        path.moveTo(cx + cos(ang) * r1, cy + sin(ang) * r1)
        path.lineTo(cx + cos(ang + half) * r2, cy + sin(ang + half) * r2)
        path.lineTo(cx + cos(ang - half) * r2, cy + sin(ang - half) * r2)
        path.close()
        p.style = Paint.Style.FILL
        p.color = k(0xFFE53935)
        c.drawPath(path, p)
        path.reset()
        path.moveTo(cx - cos(ang) * r1, cy - sin(ang) * r1)
        path.lineTo(cx + cos(ang + half) * r2, cy + sin(ang + half) * r2)
        path.lineTo(cx + cos(ang - half) * r2, cy + sin(ang - half) * r2)
        path.close()
        p.color = k(0xFFB0BEC5)
        c.drawPath(path, p)
    }

    private fun drawToast(c: Canvas) {
        if (toastT <= 0f || toast.isEmpty() || screen == 2) return
        val d = density
        p.textSize = 16f * d
        p.typeface = Typeface.DEFAULT_BOLD
        val tw = p.measureText(toast)
        val cx = width / 2f
        val cy = height * 0.84f
        rr(c, cx - tw / 2f - 18f * d, cy - 22f * d, cx + tw / 2f + 18f * d, cy + 14f * d, 18f * d, k(0xCC000000))
        text(c, toast, cx, cy, 16f * d, k(0xFFFFFFFF))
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

    // ----------------------------------------------------------------- intro
    private fun drawIntro(c: Canvas) {
        val d = density
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val white = k(0xFFFFFFFF)
        c.drawRect(0f, 0f, w, h, bgPaint)
        val t = introT
        if (t < 3.2f) {
            val ph = if (t < 1.6f) t else t - 1.6f
            val a = min(1f, ph / 0.4f) * min(1f, (1.6f - ph) / 0.4f)
            if (t < 1.6f) {
                // studio banner
                val bw = 270f * d
                val bt = h * 0.30f
                rr(c, cx - bw / 2f, bt, cx + bw / 2f, bt + 88f * d, 12f * d, fade(white, a))
                text(c, "RUSH GAMES", cx, bt + 58f * d, 34f * d, fade(k(0xFF2E7BE0), a))
                text(c, "presents", cx, bt + 120f * d, 15f * d, fade(white, a * 0.85f))
                // second logo block
                val ly = h * 0.62f
                circle(c, cx - 110f * d, ly, 46f * d, fade(white, a))
                circle(c, cx - 110f * d, ly, 36f * d, fade(k(0xFF8E44E0), a))
                text(c, "PIZZA", cx + 20f * d, ly - 4f * d, 38f * d, fade(white, a))
                text(c, "RUSH", cx + 20f * d, ly + 34f * d, 38f * d, fade(white, a))
                if (a > 0.5f) drawPizza(c, cx - 110f * d, ly, 24f * d, true)
            } else {
                // title
                val s = 0.8f + 0.2f * min(1f, ph / 0.5f)
                drawPizza(c, cx, h * 0.34f, 70f * d * s, true)
                text(c, "PIZZA RUSH", cx, h * 0.50f, 54f * d * s, fade(white, a))
                text(c, "Cook. Serve. Grow.", cx, h * 0.50f + 44f * d, 18f * d, fade(white, a * 0.9f))
            }
        } else {
            val f = ((t - 3.2f) / 2.0f).coerceIn(0f, 1f)
            val tip = tips[(t * 0.9f).toInt() % tips.size]
            text(c, tip, cx, h * 0.44f, 17f * d, white)
            val bw = 260f * d
            val l = cx - bw / 2f
            val tp = h * 0.47f
            val bt = tp + 36f * d
            p.style = Paint.Style.STROKE
            p.strokeWidth = 3f * d
            p.color = white
            c.drawRoundRect(l, tp, l + bw, bt, 18f * d, 18f * d, p)
            rr(c, l + 6f * d, tp + 6f * d, l + 6f * d + (bw - 12f * d) * f, bt - 6f * d, 12f * d, white)
            text(c, "Loading...", cx, bt + 34f * d, 14f * d, fade(white, 0.8f))
        }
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
        rr(
            c, collectRect.left, collectRect.top, collectRect.right, collectRect.bottom, 16f * m,
            if (ready) k(0xFF43A047) else k(0xFF8D8D8D)
        )
        text(c, "COLLECT", collectRect.centerX(), collectRect.top + 22f * m, 14f * m, white)
        text(
            c, "+$" + pending, collectRect.centerX(), collectRect.top + 40f * m, 14f * m,
            if (ready) k(0xFFFFF59D) else k(0xFFDDDDDD)
        )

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
                    drawStar(
                        c, r.left + 84f * m + s * 26f * m, r.top + 50f * m, 10f * m,
                        if (s < bestStars[i]) k(0xFFFFC107) else k(0xFFCFC6B4)
                    )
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
            rr(
                c, b.left, b.top, b.right, b.bottom, 14f * m,
                if (maxed) k(0xFF9E9E9E) else if (can) k(0xFF43A047) else k(0xFFBDBDBD)
            )
            text(c, if (maxed) "MAX" else "$" + perkCost(lv), b.centerX(), b.centerY() + 6f * m, 16f * m, white)
        }

        text(c, "Finish levels and hire staff to earn idle income", cx, y0 + 742f * m, 11f * m, k(0xFFFFF3E0))
    }
}
