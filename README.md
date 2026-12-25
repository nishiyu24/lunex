# Lunex

**Inspired by ComputerCraft**  
Lunex is a programming and automation mod that transforms your Minecraft world into a fully scriptable sandbox.

Read [Lunex Docs](https://nishiyu24.github.io/lunex/) for scripting guides, examples and the behavior tree reference.
For offline use, open [docs/guide/index.html](docs/guide/index.html) in your browser.
The [design and implementation plan](docs/DESIGN_PLAN.md) is available in Japanese.

> **NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**

---

### Requirements

- Minecraft 1.21.1 with NeoForge
- [Enderframe](https://github.com/nishiyu24/EnderFrameLib) 2.0.0 or later (below 3), on **both** the client and the server. It is not published yet, so for now you build it yourself.

### Building

```sh
bash scripts/enderframe-repo.sh   # once, and again when gradle.properties pins another Enderframe commit
./gradlew build
./gradlew runGameTestServer       # in-game tests on a headless server (uses run/gametest)
```

The script builds the pinned Enderframe commit into `.enderframe/repo`. It uses `../EnderFrameLib` if that folder has the commit and GitHub otherwise.
`./gradlew build` also runs the unit tests. The ones that need Node or the .NET 10 SDK are skipped when it is not installed (CI fails instead).

---

### Key Features

**Scripting & Automation (Lunex Script)**  
Write programs in Lunex Script (`.cs`), Lunex's own statically typed language that is moving to a subset of C#: one class per file deriving from the host's base class (`public class Program : ComputerScript { public override void Main() { … } }`), `;`, `int` / `double`, `async` / `await`.  
Programs are type-checked and compiled before they run, so most mistakes are reported with a line and column instead of failing mid-run.

**Computers and Machines**  
Use a Computer to open a monitor in front of the world, with a terminal, your programs and a simulation tab.  
Build a machine from blocks of Minecraft and other mods in a 16×16×16 frame, let Lunex measure it where it stands, and turn it into one block that looks like a small copy of it.  
Build a Computer in, and the block becomes an Advanced Machine with its own desktop, terminal and programs.

**Custom Mob Engine**  
Build unique creatures from the ground up.  
Use a skill-tree style Trait system — insert materials to unlock deeper traits — and script complex AI behaviors as shared Lunex Script programs that build behavior trees.  
The system is event-driven / subscription-based, so you don’t need to write loops for most tasks.

**Advanced Logistics & Storage**  
Construct modular multi-block mainframe storages to manage items, fluids, and data.  
Orchestrate complex logistics networks across your entire base.

**In-Game Web Rendering (HTML & CSS)**  
Design interactive UIs with standard HTML and CSS, and render them directly in-game.  
- Works with regular screens, handheld screens, and AR glasses  
- Handheld screens can be upgraded into smartphone-like devices  
- AR glasses support overlay-style information display (similar to Wila / Neat)  
- CSS animations are fully supported  
- No Chromium embedded — the entire mod stays around **14MB**

**Advanced External Integration**  
Native support for HTTP requests and WebSocket connections.  
Parse JSON and TXT files directly in-game for real-time data synchronization with external APIs and servers.

**Developer-Friendly Environment**  
- In-game editor for computer programs, screens, mob programs and shared AIs: drag-and-drop blocks or text, syntax colors, checks as you type, drafts and conflict-safe saving  
- Browser editor (Monaco) with code completion, a block view and integrated API documentation  
- Templates included for quick start  
- `async` / `await` and events instead of busy loops; every script runs within a per-tick instruction budget, so a runaway loop does not freeze the server

**High Customizability**  
- Blocks can change appearance freely (chameleon system)  
- Full GeckoLib support — Blockbench models work out of the box  
- Default textures are also fully supported

---

### Design Philosophy

Lunex is built around **its own scripting language, Lunex Script**, as the core.

- No forced polling — only automatic block entity sync and event-driven messaging  
- Loop-heavy code is discouraged by design (though still possible)  
- Server load is carefully considered from the ground up

---

Connect every element of your world.  
Unleash your coding creativity.  
Build the ultimate automated nexus.
