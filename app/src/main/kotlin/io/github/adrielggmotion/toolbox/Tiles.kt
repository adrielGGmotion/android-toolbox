package io.github.adrielggmotion.toolbox

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.CopyOnWriteArraySet

/** Quick settings tiles. A few tools have their own, and six free ones take any tool you like. */
object Tiles {
    /** Tools without a switch that still make sense as a tile. */
    val actions =
        mapOf<String, () -> Res>(
            "sweep" to { Sweeper.run() },
            "shot" to { CleanShot.run(false) },
            "kill" to { Front.close() },
            "pin" to { Front.pin() },
            "ime" to { Keyboards.next() },
            "eye" to { Eyedropper.grab() },
            "record" to { Recorder.toggle() },
        )

    private val fixed =
        mapOf(
            "red" to RedTile::class.java,
            "dots" to DotsTile::class.java,
            "dim" to DimTile::class.java,
            "hz" to HzTile::class.java,
            "awake" to AwakeTile::class.java,
            "freeze" to FreezeTile::class.java,
        )
    private val slots =
        listOf(
            SlotOne::class.java,
            SlotTwo::class.java,
            SlotThree::class.java,
            SlotFour::class.java,
            SlotFive::class.java,
            SlotSix::class.java,
        )
    internal val listening = CopyOnWriteArraySet<LiveTile>()

    fun refresh() = listening.forEach { it.paint() }

    fun slot(cls: Class<*>): String? = home.getString("slot_${cls.simpleName}", null)

    /** The tool behind a tile, or nothing for the modes tile and for free ones. */
    fun toolOf(tile: ComponentName): String? =
        (fixed.entries.firstOrNull { it.value.name == tile.className }?.key
                ?: slots.firstOrNull { it.name == tile.className }?.let(::slot))
            ?.takeIf { Toolbox.of(it) != null }

    fun offer(a: Screen, tool: Tool) {
        val own = fixed[tool.id]
        val cls: Class<out TileService> =
            own
                ?: slots.firstOrNull { slot(it) == tool.id }
                ?: slots.firstOrNull { slot(it) == null }
                ?: return a.sheet { close ->
                        addView(a.text("All six free tiles are taken", 24, 700))
                        wide(
                            a.text("Pick the one to replace with ${tool.name}.", 16, 400, a.c.soft),
                            6,
                        )
                        slots.forEach { s ->
                            wide(
                                a.button(Toolbox.of(slot(s) ?: "")?.name ?: "Empty") {
                                    close()
                                    take(a, s, tool)
                                },
                                10,
                            )
                        }
                    }
                    .let {}
        take(a, cls, tool)
    }

    private fun take(a: Screen, cls: Class<out TileService>, tool: Tool) {
        if (cls in slots) {
            home.edit().putString("slot_${cls.simpleName}", tool.id).apply()
            a.packageManager.setComponentEnabledSetting(
                ComponentName(a, cls),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        refresh()
        if (Build.VERSION.SDK_INT < 33)
            return a.say("Now edit your quick settings and drag the Android Toolbox tile in.")
        a.getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(a, cls),
            tool.name,
            Icon.createWithResource(a, tool.icon),
            a.mainExecutor,
        ) { r ->
            when (r) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    a.say("${tool.name} is in your quick settings")
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    a.say("It's already in your quick settings")
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> {}
                else -> a.say("Your phone didn't answer. Edit quick settings and drag the tile in.")
            }
        }
    }
}

/** A tile that follows changes made anywhere in the app while quick settings is open. */
abstract class LiveTile : TileService() {
    override fun onStartListening() {
        Tiles.listening += this
        paint()
    }

    override fun onStopListening() {
        Tiles.listening -= this
    }

    override fun onDestroy() {
        Tiles.listening -= this
        super.onDestroy()
    }

    abstract fun paint()
}

abstract class ToolTileService(private val id: String?) : LiveTile() {
    private fun tool(): Tool? = Toolbox.of(id ?: Tiles.slot(javaClass) ?: "")

    override fun paint() {
        val t = qsTile ?: return
        val tool = tool()
        if (tool == null) {
            t.label = "Free tile"
            t.subtitle = "Pick a tool"
            t.state = Tile.STATE_INACTIVE
        } else {
            val on = tool.plug?.isOn() ?: false
            t.label = tool.name
            t.icon = Icon.createWithResource(this, tool.icon)
            t.subtitle =
                if (on) tool.plug!!.status() else if (tool.plug == null) "Tap to run" else "Off"
            t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        }
        t.updateTile()
    }

    override fun onClick() {
        val tool = tool() ?: return show(Intent(this, MainActivity::class.java))
        val plug = tool.plug
        if (plug == null) return Work.io { Tiles.actions[tool.id]?.invoke()?.let(Bus::report) }
        val on = !plug.isOn()
        // Anything that needs a question or a permission opens the app instead.
        if (
            on &&
                (!Rescue.known ||
                    tool.need.missing() != null ||
                    tool.id in Countdown.risky ||
                    plug.warning != null ||
                    tool.id == "freeze" && FreezePlug.picked().isEmpty())
        )
            return show(ToolActivity.intent(this, tool.id))
        Work.io {
            plug.turn(on).let { if (it.ok) Outlet.forget(tool.id) else Bus.report(it) }
            Bus.changed()
        }
    }

    protected fun show(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34)
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    i.hashCode(),
                    i,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}

class RedTile : ToolTileService("red")

class DotsTile : ToolTileService("dots")

class DimTile : ToolTileService("dim")

class HzTile : ToolTileService("hz")

class AwakeTile : ToolTileService("awake")

class FreezeTile : ToolTileService("freeze")

class SlotOne : ToolTileService(null)

class SlotTwo : ToolTileService(null)

class SlotThree : ToolTileService(null)

class SlotFour : ToolTileService(null)

class SlotFive : ToolTileService(null)

class SlotSix : ToolTileService(null)

class ModesTile : LiveTile() {
    override fun paint() {
        val t = qsTile ?: return
        val now = Modes.all().firstOrNull { it.id == Modes.active && !Modes.sleeping }
        t.subtitle = now?.name ?: "None"
        t.icon = Icon.createWithResource(this, now?.icon ?: R.drawable.ic_star)
        t.state = if (now == null) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        t.updateTile()
    }

    override fun onClick() {
        val i = Intent(this, ModesSheetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34)
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE)
            )
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}

/** Only wakes up after a restart when the person asked for that. It's switched off otherwise. */
class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: android.content.Context, i: Intent) {
        // App.onCreate has already called Held.resume. Shizuku tools follow when Shizuku starts.
        if (i.action == Intent.ACTION_BOOT_COMPLETED) HoldService.sync()
    }

    companion object {
        fun enable(on: Boolean) =
            app.packageManager.setComponentEnabledSetting(
                ComponentName(app, BootReceiver::class.java),
                if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
    }
}
