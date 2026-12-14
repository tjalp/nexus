# Minigame Architecture & Implementation Plan

**Target Platform:** Minecraft Paper 26.3 (Paperweight Mojang Mappings, Java 25, Kotlin)  
**Project:** Nexus Plugin (`net.tjalp.nexus.feature.games`)  
**Status:** Architecture Proposal & Specification  
**Author:** Antigravity / Engineering Team  
**Date:** November 2026  

---

## 1. Executive Summary & Problem Analysis

The existing minigames system in the Nexus plugin (`net.tjalp.nexus.feature.games`) exhibits architectural fragmentation and critical safety shortcomings:

1. **Architectural Split & Incomplete Design:**  
   The codebase contains two competing paradigms:
   - `Game` / `GamePhase` (used by `FrostballFrenzyGame`, heavily coupled with manual listeners and incomplete transition loops).
   - `GameSession` / `GameLifecycle` / `GameState` (a partially started redesign containing `// TODO` stubs, never reconciled with the main codebase).

2. **Zero Protection for Player Survival State:**  
   Currently, players joining a game (like `FrostballFrenzyFightPhase`) have no inventory backup, no gamemode/experience snapshotting, and no state restoration. If a player joins while carrying diamond armor and survival gear, any server crash, disconnect, death event, or phase switch threatens permanent item loss or survival inventory contamination.

3. **Lack of World-Embedded / "Mapless" Game Support:**  
   Games assume dedicated boundaries or do not isolate survival interactions. If a game is played in the open world, players can pick up survival items, open survival chests, drop game items for bystanders, or break blocks.

4. **Rigid Game Creation Workflow:**  
   Game instances cannot easily be spawned on the fly by players (e.g., ad-hoc challenges, duels, local party minigames) without manual administrative command intervention.

This plan addresses these challenges by outlining an extensible, code-first minigame framework that supports both map-based and mapless games, dynamic on-the-fly instance creation, and a **zero-item-loss, crash-resilient player state management pipeline**.

---

## 2. Architectural Trade-Off Analysis: Hardcoded vs. Runtime Definitions

A core strategic question is whether minigames should be defined **dynamically at runtime** (via data files, generic trigger/action APIs, or scripting engines) or **hardcoded in Kotlin**.

```
                        ┌──────────────────────────────────────────────┐
                        │ Minigame Definition Architecture Evaluation  │
                        └──────────────────────┬───────────────────────┘
                                               │
               ┌───────────────────────────────┴───────────────────────────────┐
               ▼                                                               ▼
┌───────────────────────────────┐                               ┌───────────────────────────────┐
│  Option A: Runtime / Dynamic  │                               │    Option B: Code-First OOP   │
│  (Trigger/Action Engine, DSL) │                               │    (Hardcoded Kotlin Modules) │
├───────────────────────────────┤                               ├───────────────────────────────┤
│ • YAML/JSON Game Definitions  │                               │ • Idiomatic Kotlin Classes    │
│ • Generic Triggers & Actions  │                               │ • Direct Paper 26.3 & NMS API │
│ • Scriptable / Configurable   │                               │ • Compile-time Type Safety    │
│ • No recompile for adjustments│                               │ • Coroutine-native Lifecycle  │
└──────────────┬────────────────┘                               └──────────────┬────────────────┘
               │                                                               │
     [High Complexity & Fragility]                                   [Maximum Power & Reliability]
               │                                                               │
               └───────────────────────────────┬───────────────────────────────┘
                                               │
                                               ▼
                              ┌───────────────────────────────────┐
                              │     FINAL DECISION: OPTION B      │
                              │ Code-First + Configurable Dialogs │
                              └───────────────────────────────────┘
```

### Option A: Runtime Game Definitions & Saving (Trigger/Action API)

In this model, games are declared in configuration files (YAML, JSON) or via an in-game builder GUI. The plugin exposes an internal "API" composed of triggers (`on_hit`, `on_timer_tick`, `on_zone_enter`) and actions (`give_item`, `teleport_player`, `add_score`, `broadcast_title`).

* **Pros:**
  - Non-developers / administrators can tweak rules or create basic game variations without recompiling the plugin.
  - Potential to store and load games dynamically across a network.
  - Defaults can be customized per server instance.

* **Cons:**
  - **Severe Complexity Overhead:** Crafting a trigger/action engine is essentially implementing an ad-hoc, poorly typed programming language.
  - **Inability to Express Complex Mechanics:** Highly customized mechanics (e.g., custom snowball knockback curves, NMS mob pathfinding goals like `FrostballFrenzyGoal`, custom display packets, bossbar gradients) are either impossible or excruciatingly messy to express in YAML triggers.
  - **Debugging Nightmare:** Runtime logic errors have no compile-time checks, stack traces become opaque, and runtime performance suffers from continuous reflection and dynamic dispatch.
  - **High Maintenance:** Diverts focus away from polishing gameplay into maintaining an internal scripting engine.

---

### Option B: Code-First Hardcoded Minigames (Extensible OOP + Kotlin Framework)

In this model, each minigame is a first-class Kotlin class inheriting from robust abstract framework base classes (`MinigameDefinition`, `MinigameInstance`, `MinigamePhase`). Reusable game components (timers, scoreboards, bossbars, team managers, boundaries) are shared via composition.

* **Pros:**
  - **Full Power of Kotlin & Paper 26.3:** Native access to Coroutines, Paper Dialogs, packet managers, NMS entity handles, Adventure Components, MiniMessage gradients, and listeners.
  - **Type Safety & IDE Support:** Full compiler verification, IDE autocompletion, refactoring tools, and clear stack traces.
  - **Zero Meta-Layer Overhead:** Direct execution without dynamic interpreters or trigger parsers.
  - **Rapid Iteration:** Writing a new game is as simple as creating a new subclass and registering it in a single line.
  - **Hybrid Flexibility:** While game logic is in code, **parameters** (e.g., countdown times, min/max players, win thresholds, damage multipliers) remain fully configurable via Paper Dialogs and YAML configuration files.

* **Cons:**
  - Adding a completely new minigame mode requires a plugin recompile and server reload/restart.

---

### The Decision: Option B (Code-First Architecture with Configurable Dialogs)

**Decision:** We choose **Option B**.

Building a generic runtime trigger engine for Paper minigames is an anti-pattern for this project. Minecraft minigames derive their fun from bespoke, tactile mechanics (custom physics, particle animations, tailored sound design, specialized entity AI) that cannot be cleanly abstracted into generic triggers without immense bloat.

By adopting a **Code-First Architecture**, minigame definitions are authored in Kotlin, while game hosts and admins can still adjust game parameters dynamically at runtime using Paper 26.3 Dialogs and settings interfaces.

---

## 3. High-Level System Architecture

The redesigned system replaces the disconnected classes (`Game`, `GameSession`, `GameLifecycle`) with a clean 4-tier hierarchy:

```
┌────────────────────────────────────────────────────────────────────────┐
│                          1. Registry Layer                             │
│       MinigameRegistry (Game Types, Metadata, Factory Methods)         │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │ Instantiates on demand
                                    ▼
┌────────────────────────────────────────────────────────────────────────┐
│                          2. Session Layer                              │
│   MinigameInstance (ID, Host, Settings, Players, StateMachine, Scope)  │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │ Drives through
                                    ▼
┌────────────────────────────────────────────────────────────────────────┐
│                           3. Phase Layer                               │
│     MinigamePhase (WaitingPhase -> CountdownPhase -> PlayPhase -> ...) │
│       • Phase-Scoped Events & Tasks (Auto-disposed upon transition)    │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │ Protects
                                    ▼
┌────────────────────────────────────────────────────────────────────────┐
│                       4. Protection & Safety                           │
│   PlayerStateController (WAL File Persistence, Full Snapshot Restore)  │
│   SurvivalIsolationGuard (Bystander protection, Block/Item Lockdown)   │
└────────────────────────────────────────────────────────────────────────┘
```

### Component Breakdown

| Component | Responsibility |
| :--- | :--- |
| **`MinigameType<T : MinigameInstance>`** | Descriptor object containing game identity, display names, tags (`MAPLESS`, `PVP`, `ARENA`), default settings, and the factory function `(context) -> T`. |
| **`MinigameRegistry`** | Central registry where Kotlin minigame definitions are registered. Provides lookup by key, command completions, and dynamic creation triggers. |
| **`MinigameInstance`** | The runtime container for an active match. Owns the unique match ID, dedicated coroutine scheduler fork (`game/$id`), participant roster, scoreboard, team manager, and current phase. |
| **`MinigamePhase`** | A distinct step in the game's lifecycle (e.g., `WaitingPhase`, `ActiveFightPhase`, `CelebrationPhase`). Encapsulates phase-specific listeners, timers, and game logic. Automatically unregisters its resources upon transition. |
| **`PlayerStateController`** | Zero-loss player snapshotting and recovery engine. Persists player inventories and vitals to disk via Write-Ahead Logging (WAL) before any gameplay modifications occur. |
| **`SurvivalIsolationGuard`** | Intercepts survival events (block placing/breaking, dropping items, opening chests, bystander PvP) to isolate minigame players from the survival economy. |

---

## 4. State Machine & Lifecycle Flow

Each minigame instance operates as a deterministic finite-state machine (FSM).

```mermaid
stateDiagram-v2
    [*] --> Initializing : createGame(type, host)
    Initializing --> Waiting : setup complete
    
    state Waiting {
        [*] --> CheckMinPlayers
        CheckMinPlayers --> WaitingForPlayers : count < minPlayers
        CheckMinPlayers --> CountdownToStart : count >= minPlayers
        CountdownToStart --> WaitingForPlayers : player leaves & count < minPlayers
    }

    Waiting --> Starting : Countdown finishes
    Starting --> ActivePlay : Snapshots saved to disk & Loadouts applied
    
    state ActivePlay {
        [*] --> RoundInProgress
        RoundInProgress --> SuddenDeath : timer expires & tie
        RoundInProgress --> VictoryConditionMet : win condition
        SuddenDeath --> VictoryConditionMet
    }

    ActivePlay --> Concluding : Match finished / Winner decided
    Concluding --> CleaningUp : Results broadcast & podium celebration
    
    state CleaningUp {
        [*] --> RestoreInventories
        RestoreInventories --> DeleteWALBackups
        DeleteWALBackups --> TeleportOrigin
        TeleportOrigin --> ResetScoreboards
    }

    CleaningUp --> [*] : Game disposed & removed from active list
```

### Transition Contracts

Every `MinigamePhase` adheres to an explicit lifecycle contract:

```kotlin
interface MinigamePhase : Disposable {
    val game: MinigameInstance
    
    /** Called when the phase is first loaded before players are introduced. */
    suspend fun onLoad(previousPhase: MinigamePhase?) {}
    
    /** Called when the phase becomes active. Tasks and timers start here. */
    suspend fun onStart(previousPhase: MinigamePhase?)
    
    /** Evaluates whether an entity is permitted to join in this phase. */
    fun canJoin(player: Player): JoinResult = JoinResult.Success
    
    /** Invoked when a player joins during this phase. */
    suspend fun onPlayerJoin(player: Player)
    
    /** Invoked when a player leaves during this phase. */
    suspend fun onPlayerLeave(player: Player, reason: LeaveReason)
    
    /** Automatically unregisters event listeners and cancels phase tasks. */
    override fun dispose()
}
```

---

## 5. Bulletproof Player State & Inventory Protection ("Zero-Loss Guarantee")

### The Threat Model

Minigames operating on a survival server face five critical failure scenarios:

1. **Server Hard Crash / SIGKILL / Power Outage:** The JVM terminates abruptly while players are in a minigame holding game-specific items (e.g. infinite snowballs). If snapshots are in-memory only, the survival inventory is permanently lost.
2. **Player Disconnection / Crash:** A player's client crashes or disconnects during the game. When they reconnect hours later, the game instance no longer exists.
3. **Vanilla Death Event:** A player dies inside a minigame. Vanilla mechanics drop their items onto the ground or clear their inventory upon respawn.
4. **Orderly Server Shutdown / Reload:** The server stops (`/stop`) or reloads. Games must cleanly flush and restore all players before the plugin unloads.
5. **Survival Bleed-through:** A player picks up valuable survival ores dropped nearby or drops minigame items into a survival chest.

---

### The Zero-Loss State Architecture

To guarantee zero item loss under any circumstance, the system utilizes a **Write-Ahead Logging (WAL)** persistent storage model.

```
[Player Attempts to Join]
           │
           ▼
[Capture Complete PlayerStateSnapshot]
           │
           ▼
[Write Snapshot to Disk: plugins/Nexus/backups/minigames/{uuid}.json]
           │
     (Sync to Disk)
           │
   ┌───────┴───────┐
   │ Success?      │
   ├───────────────┤
   │ NO  ──► Abort join immediately, alert player, leave inventory untouched.
   │ YES ──► Proceed to clear inventory & apply minigame loadout.
   └───────┬───────┘
           │
           ▼
[Game Plays Out / Server Runs]
           │
   ┌───────┴─────────────────────────────────────────────┐
   ▼                                                     ▼
[Normal Game End / Leave]                     [Server Crash / Hard Exit]
   │                                                     │
   ▼                                                     ▼
[Clear Minigame Items]                        [Server Boots Back Up]
   │                                                     │
   ▼                                                     ▼
[Restore State from Snapshot]                 [Player Logs In (PlayerJoinEvent)]
   │                                                     │
   ▼                                                     ▼
[Verify Restoration]                          [Scan: backup file exists?]
   │                                                     │
   ▼                                                     ▼
[Delete Disk Backup File]                     [Restore State Immediately from Disk]
                                                         │
                                                         ▼
                                              [Delete Disk Backup File]
```

### Complete Snapshot Payload

The `PlayerStateSnapshot` captures the entire survival identity of a player:

```kotlin
data class PlayerStateSnapshot(
    val playerUuid: UUID,
    val timestamp: Instant,
    val gameId: String,
    
    // Inventory Serialization (Paper ItemStacks serialized to NBT / Base64 / Configurate)
    val inventoryContents: Array<ItemStack?>,
    val armorContents: Array<ItemStack?>,
    val extraContents: Array<ItemStack?>, // Offhand
    val enderChestContents: Array<ItemStack?>? = null,
    val cursorItem: ItemStack? = null,
    
    // Vitals & Progression
    val health: Double,
    val maxHealth: Double,
    val absorptionAmount: Double,
    val foodLevel: Int,
    val saturation: Float,
    val exhaustion: Float,
    val totalExperience: Int,
    val expLevel: Int,
    val expProgress: Float,
    
    // Mechanics & Physics
    val gameMode: GameMode,
    val isFlying: Boolean,
    val allowFlight: Boolean,
    val walkSpeed: Float,
    val flySpeed: Float,
    val fireTicks: Int,
    val remainingAir: Int,
    val fallDistance: Float,
    
    // Status Effects
    val activePotionEffects: Collection<PotionEffect>,
    
    // Position (Used to return player to exact original spot)
    val returnLocation: LocationSnapshot
)
```

### Persistence & Storage Strategy

Snapshots are stored in individual JSON files under:
`plugins/Nexus/data/minigame_backups/<player-uuid>.json`

* Writing uses an atomic file write (`.tmp` file written and atomically renamed to `.json`) to prevent corrupted files if a crash occurs mid-write.
* Snapshot data uses Paper's native `ItemStack.serializeAsBytes()` to preserve custom model data, PDC (Persistent Data Container) tags, enchantments, and lore with 100% fidelity.

### Fail-Safe Handlers

1. **Player Reconnect Recovery (`PlayerJoinEvent`):**
   ```kotlin
   @EventHandler(priority = EventPriority.LOWEST)
   fun onPlayerJoin(event: PlayerJoinEvent) {
       val player = event.player
       val backup = stateController.findPendingBackup(player.uniqueId) ?: return
       
       NexusPlugin.logger.warning("Found un-restored minigame state for ${player.name} (${player.uniqueId}). Restoring survival inventory...")
       stateController.restorePlayerState(player, backup)
   }
   ```

2. **Server Shutdown Flusher (`onDisable`):**
   ```kotlin
   override fun onDisable() {
       minigameManager.activeGames.forEach { game ->
           game.participants.forEach { player ->
               stateController.restoreAndClear(player)
           }
       }
   }
   ```

3. **Virtual Death (No True Vanilla Death):**
   In minigames, players never trigger vanilla `PlayerDeathEvent`. Instead, incoming lethal damage is intercepted via `EntityDamageEvent` (cancelled or clamped to 1 HP), immediately triggering `game.onPlayerEliminated(player)` and transitioning the player to spectator mode without dropping any items.

---

## 6. Mapless / "Anywhere in the World" Engine

Certain minigames (such as Frostball Frenzy, Tag, Anvil Dodge, Quick PvP Duels) do not require a separate dedicated world or schematic. They can occur directly inside the survival world on the fly.

### Spatial Arena Anchors & Bounds

When an ad-hoc game begins in the world:
1. **Anchor Point:** The host's location (or the geometric median of all participants) is designated as the `ArenaAnchor`.
2. **Dynamic Boundary:** A spherical or cylindrical zone (e.g., radius 35 blocks) is established.
3. **Visual Cues:** World boundaries are demarcated with particle borders (e.g., dust particles or world border packets sent via `PacketManager`) visible only to participants.

```
       Bystander Area (Survival)
              ┌─────────────────────────────────────┐
              │                                     │
              │       Active Minigame Zone          │
              │         (Radius: 35m)               │
              │                                     │
              │             Participant A           │
              │                  *                  │
              │               Anchor                │
              │                 (O)                 │
              │                                     │
              │         Participant B               │
              │                                     │
              └─────────────────────────────────────┘
       Bystander Area (Survival)
```

### Survival Isolation Rules (`SurvivalIsolationGuard`)

When a game is tagged as `MAPLESS`, the `SurvivalIsolationGuard` activates the following protections for all participants:

* **Item Drop & Pickup Lockdown:**
  - `PlayerDropItemEvent` -> Cancelled (players cannot drop minigame items on the ground).
  - `EntityPickupItemEvent` -> Cancelled (participants cannot pick up survival items dropped nearby).
* **Block Interaction Lockdown:**
  - `BlockBreakEvent` / `BlockPlaceEvent` -> Cancelled (cannot alter the survival environment).
  - `PlayerInteractEvent` -> Cancelled for chests, shulker boxes, barrels, furnaces, crafting tables, and hoppers.
* **Bystander Separation:**
  - Participants cannot deal damage to non-participants or non-game entities (e.g. player pets, farm animals).
  - Projectiles launched by participants pass through or do not damage bystanders.
  - Non-participants cannot damage participants.
* **Zero World Residue:**
  - Projectiles (snowballs, arrows) that miss their target are deleted upon block impact.
  - No temporary blocks remain behind when the game concludes or disposes.

---

## 7. Dynamic Game Creation & Host Model

Games can be instantiated on the fly under two distinct ownership models:

```
                           ┌───────────────────────────┐
                           │   Game Creation Engine    │
                           └─────────────┬─────────────┘
                                         │
                 ┌───────────────────────┴───────────────────────┐
                 ▼                                               ▼
   ┌───────────────────────────┐                   ┌───────────────────────────┐
   │     Player-Hosted Game    │                   │     System-Hosted Game    │
   ├───────────────────────────┤                   ├───────────────────────────┤
   │ • Created via /game create│                   │ • Scheduled server event  │
   │ • Duel or party challenge │                   │ • Global broadcast invite │
   │ • Host controls settings  │                   │ • Auto-queuing matchmaker │
   │ • Ends if host abandons   │                   │ • Persists across matches │
   └───────────────────────────┘                   └───────────────────────────┘
```

### Player-Hosted Games
- **Command:** `/game create frostball_frenzy`
- The creating player is assigned as `GameHost.Player(uuid)`.
- The host receives a Paper 26.3 Settings Dialog to configure game parameters (minimum players, match duration, boundaries).
- The host can issue invitations via clickable chat components:  
  `[Steve invited you to Frostball Frenzy! Click to Join]` (`/game join <id>`).
- If the host disconnects during the lobby phase, ownership transfers to the next senior participant or cleanly dissolves.

### System-Hosted Games
- **Command:** `/game system-create frostball_frenzy --global`
- Scheduled automatically by server event timers or administrators.
- Host is `GameHost.System`.
- Open to the entire server with automatic countdown triggers once minimum player thresholds are met.

---

## 8. Developer Experience: Creating a Minigame

To illustrate how easy extending the system is under this code-first model, here is how a developer implements a new minigame (e.g., an Anvil Dodge game):

### Step 1: Define the Game Class

```kotlin
package net.tjalp.nexus.feature.games.anvildodge

import net.tjalp.nexus.feature.games.core.*
import net.tjalp.nexus.feature.games.core.phase.*

class AnvilDodgeGame(
    feature: GamesFeature,
    id: String,
    host: GameHost
) : MinigameInstance(feature, id, host, AnvilDodgeDefinition) {

    override val settings = AnvilDodgeSettings()

    override val initialPhase: MinigamePhase
        get() = AnvilDodgeWaitingPhase(this)
}
```

### Step 2: Define Game Type & Metadata

```kotlin
object AnvilDodgeDefinition : MinigameDefinition<AnvilDodgeGame> {
    override val id = "anvil_dodge"
    override val displayName = Component.text("Anvil Dodge", NamedTextColor.GOLD)
    override val flags = setOf(GameFlag.MAPLESS, GameFlag.PVP_DISABLED)
    
    override fun createInstance(feature: GamesFeature, id: String, host: GameHost): AnvilDodgeGame {
        return AnvilDodgeGame(feature, id, host)
    }
}
```

### Step 3: Implement Game Phases with Scoped Events

```kotlin
class AnvilDodgePlayPhase(override val game: AnvilDodgeGame) : MinigamePhase, Listener {

    private val scheduler = game.scheduler.fork("phase/play")

    override suspend fun onStart(previousPhase: MinigamePhase?) {
        registerEvents()
        
        // Schedule falling anvils over active participants
        scheduler.repeat(interval = 20) {
            game.participants.forEach { player ->
                val spawnLoc = player.location.add(0.0, 15.0, 0.0)
                player.world.spawn(spawnLoc, FallingBlock::class.java) { anvil ->
                    anvil.blockData = Material.DAMAGED_ANVIL.createBlockData()
                    anvil.dropItem = false
                }
            }
        }
    }

    @EventHandler
    fun onAnvilHit(event: EntityDamageEvent) {
        val player = event.entity as? Player ?: return
        if (!game.isParticipant(player)) return
        
        if (event.cause == EntityDamageEvent.DamageCause.FALLING_BLOCK) {
            event.isCancelled = true // Prevent vanilla death
            game.eliminatePlayer(player, eliminationMessage = "${player.name} was crushed!")
            
            if (game.aliveParticipants.size <= 1) {
                game.transitionTo(AnvilDodgeEndingPhase(game, game.aliveParticipants.firstOrNull()))
            }
        }
    }

    override fun dispose() {
        unregisterEvents()
        scheduler.dispose()
    }
}
```

### Step 4: Register in `GamesFeature`

```kotlin
// In GamesFeature.kt
fun registerDefaultGames() {
    registerGame(FrostballFrenzyDefinition)
    registerGame(AnvilDodgeDefinition)
}
```

Adding a brand new game requires **zero boilerplate**, **no YAML parsing**, guarantees **100% inventory safety**, and provides **full Paper 26.3 feature access**.

---

## 9. Implementation Roadmap

```mermaid
flowchart TD
    subgraph Phase 1: Core Foundation & Safety
        A1[Build PlayerStateSnapshot Engine] --> A2[Implement Write-Ahead Log Persistence]
        A2 --> A3[Add PlayerJoin Crash Recovery Hook]
        A3 --> A4[Verify Unit Tests & Simulated JVM Kill Tests]
    end

    subgraph Phase 2: Architecture Unification
        B1[Deprecate Old Game & GameSession Classes] --> B2[Implement MinigameInstance & MinigamePhase FSM]
        B2 --> B3[Implement MinigameRegistry & GameDefinition]
        B3 --> B4[Implement Scoped Coroutine Schedulers & Event Listeners]
    end

    subgraph Phase 3: World & Survival Sandbox
        C1[Implement SurvivalIsolationGuard] --> C2[Implement Mapless Spatial Anchors & Particle Bounds]
        C2 --> C3[Enforce Bystander & Container Protection]
    end

    subgraph Phase 4: Migration & Refactoring
        D1[Migrate Frostball Frenzy to New Architecture] --> D2[Refactor GameCommand for Dynamic Creation]
        D2 --> D3[Add Paper 26.3 Settings Dialogs]
    end

    Phase 1 --> Phase 2 --> Phase 3 --> Phase 4
```

### Milestone Details

* **Phase 1: Zero-Loss Player State Controller**
  - Implement `PlayerStateSnapshot` with full NBT item serialization.
  - Build atomic JSON write system under `plugins/Nexus/data/minigame_backups/`.
  - Add crash-recovery listener on `PlayerJoinEvent`.
  - Verify state restoration through artificial server kill tests (`kill -9` / process termination).

* **Phase 2: Framework Unification**
  - Merge the half-finished `GameSession` / `GameLifecycle` concepts into `MinigameInstance` and `MinigamePhase`.
  - Build type-safe `MinigameRegistry`.
  - Create phase transition pipeline with automated cleanup and disposable registration.

* **Phase 3: Survival Isolation Guard**
  - Build `SurvivalIsolationGuard` to prevent item dropping, block tampering, container opening, and bystander damage.
  - Implement `ArenaAnchor` for mapless games with client-side particle bounds.

* **Phase 4: Game Migration & UX**
  - Refactor `FrostballFrenzyGame` into the new architecture (`FrostballFrenzyDefinition`, `WaitingPhase`, `FightPhase`, `ResultsPhase`).
  - Upgrade `/game create <type>` with host permissions and Paper 26.3 interactive Dialogs for settings.

---

## 10. Conclusion

By selecting a **Code-First Architecture** complemented by Paper 26.3 Dialogs, the Nexus plugin eliminates the fragility and bloat of runtime trigger scripting while gaining maximum performance, complete IDE support, and infinite mechanical freedom. Coupled with **Write-Ahead Logged Player State Snapshots**, minigames can be played anywhere in the world on the fly with a mathematical guarantee that player inventories and survival progression will remain pristine, even across sudden crashes or bugs.
