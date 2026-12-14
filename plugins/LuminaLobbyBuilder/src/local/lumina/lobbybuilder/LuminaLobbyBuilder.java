package local.lumina.lobbybuilder;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Places a block plan (x y z block[data], relative) into a world, Folia-safe: one region task per chunk.
 * It only ever fills AIR: a check pass runs first and the build refuses to start if any target is not air.
 * Every placed position is written to placed-<name>.txt so /lobbybuild undo can clear exactly those blocks.
 */
public final class LuminaLobbyBuilder extends JavaPlugin {
 record Entry(int x, int y, int z, BlockData data) {}
 private volatile boolean busy;
 private org.bukkit.NamespacedKey labelKey;

 /**
  * Runs before LuminaMinigames (plugin.yml loadbefore). For each mg-templates/<game>.txt (x y z blockdata) writes
  * LuminaMinigames/templates/<game>.yml in that plugin's own format, stamped with the real world UID, unless one exists.
  * LuminaMinigames then loads the floor originals at startup, so sand/anvil arenas reset correctly from the first round.
  */
 @Override public void onEnable() {
  labelKey = new org.bukkit.NamespacedKey(this, "lobby_label");
  Path src = getDataFolder().toPath().resolve("mg-templates");
  if (!Files.isDirectory(src)) return;
  World w = Bukkit.getWorlds().get(0);
  try (var files = Files.list(src)) {
   for (Path p : files.filter(x -> x.getFileName().toString().endsWith(".txt")).toList()) {
    String game = p.getFileName().toString().replace(".txt", "");
    Path out = getDataFolder().toPath().getParent().resolve("LuminaMinigames/templates/" + game + ".yml");
    if (Files.exists(out)) { getLogger().info("MG_TEMPLATE_KEEP existing " + out.getFileName()); continue; }
    org.bukkit.configuration.file.YamlConfiguration y = new org.bukkit.configuration.file.YamlConfiguration();
    y.set("world", w.getUID().toString()); int n = 0;
    for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) { if (line.isBlank()) continue; String[] q = line.trim().split(" ", 4); Bukkit.createBlockData(q[3]); y.set("blocks." + q[0] + "_" + q[1] + "_" + q[2], q[3]); n++; }
    Files.createDirectories(out.getParent()); Files.writeString(out, y.saveToString(), StandardCharsets.UTF_8);
    getLogger().info("MG_TEMPLATE_WRITTEN " + game + " blocks=" + n + " world=" + w.getName());
   }
  } catch (Exception e) { getLogger().severe("MG_TEMPLATE_FAILED " + e); }
 }

 @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
  if (!s.isOp() && s instanceof org.bukkit.entity.Player) { s.sendMessage("OP only"); return true; }
  if (a.length < 1) { s.sendMessage("/lobbybuild check|build|undo <plan> <world> <x> <y> <z>"); return true; }
  if (busy) { s.sendMessage("LOBBYBUILD busy"); return true; }
  try {
   String mode = a[0]; String name = a[1].replaceAll("[^A-Za-z0-9_.-]", ""); World w = Bukkit.getWorld(a[2]);
   int ox = Integer.parseInt(a[3]), oy = Integer.parseInt(a[4]), oz = Integer.parseInt(a[5]);
   if (w == null) throw new IllegalArgumentException("world " + a[2]);
   Path dir = getDataFolder().toPath(); Files.createDirectories(dir);
   if (mode.equals("undo")) { undo(s, w, dir.resolve("placed-" + name + ".txt")); return true; }
   if (mode.equals("labels")) { labels(w, dir.resolve(name)); return true; }
   if (mode.equals("unlabels")) { unlabels(w, ox >> 4, oz >> 4, Math.max(0, Math.min(16, oy))); return true; }
   if (mode.equals("recheck") || mode.equals("rebuild")) { rebuild(w, dir, name, mode.equals("rebuild")); return true; }
   if (mode.equals("restore")) { restore(w, dir, name); return true; }
   List<Entry> plan = new ArrayList<>();
   for (String line : Files.readAllLines(dir.resolve(name), StandardCharsets.UTF_8)) {
    if (line.isBlank()) continue; String[] p = line.trim().split(" ", 4);
    plan.add(new Entry(ox + Integer.parseInt(p[0]), oy + Integer.parseInt(p[1]), oz + Integer.parseInt(p[2]), Bukkit.createBlockData("minecraft:" + p[3])));
   }
   for (Entry e : plan) if (e.y() < w.getMinHeight() || e.y() >= w.getMaxHeight()) throw new IllegalArgumentException("outside world height y=" + e.y());
   busy = true;
   run(s, w, plan, false).thenCompose(conflicts -> {
    getLogger().info("LOBBYBUILD_CHECK plan=" + name + " blocks=" + plan.size() + " conflicts=" + conflicts);
    if (conflicts > 0 || !mode.equals("build")) return CompletableFuture.completedFuture(-1);
    return run(s, w, plan, true);
   }).whenComplete((placed, err) -> {
    busy = false;
    if (err != null) getLogger().severe("LOBBYBUILD_FAILED " + err);
    else if (placed >= 0) {
     try { List<String> out = new ArrayList<>(); for (Entry e : plan) out.add(e.x() + " " + e.y() + " " + e.z() + " " + e.data().getMaterial().name()); Files.write(dir.resolve("placed-" + name + ".txt"), out, StandardCharsets.UTF_8); }
     catch (Exception ex) { getLogger().severe("LOBBYBUILD placed list not saved: " + ex); }
     getLogger().info("LOBBYBUILD_DONE plan=" + name + " placed=" + placed + "/" + plan.size() + " origin=" + ox + "," + oy + "," + oz);
    }
   });
  } catch (Exception e) { busy = false; s.sendMessage("LOBBYBUILD error: " + e.getMessage()); getLogger().warning("LOBBYBUILD error " + e); }
  return true;
 }

 /** check (apply=false): returns how many targets are not air. apply: places the plan and returns how many were placed. */
 private CompletableFuture<Integer> run(CommandSender s, World w, List<Entry> plan, boolean apply) {
  Map<Long, List<Entry>> byChunk = new HashMap<>();
  for (Entry e : plan) byChunk.computeIfAbsent(((long) (e.x() >> 4) << 32) ^ ((e.z() >> 4) & 0xffffffffL), k -> new ArrayList<>()).add(e);
  AtomicInteger count = new AtomicInteger(); List<CompletableFuture<Void>> all = new ArrayList<>();
  for (List<Entry> list : byChunk.values()) {
   int cx = list.get(0).x() >> 4, cz = list.get(0).z() >> 4; CompletableFuture<Void> done = new CompletableFuture<>(); all.add(done);
   w.getChunkAtAsync(cx, cz, true).thenAccept(chunk -> Bukkit.getRegionScheduler().run(this, w, cx, cz, t -> {
    try {
     if (!apply) { for (Entry e : list) if (!w.getBlockAt(e.x(), e.y(), e.z()).getType().isAir()) count.incrementAndGet(); }
     else {
      // Solid blocks first, then attachables (panes, rods, stairs) so connections and supports resolve.
      list.sort(Comparator.comparingInt(e -> e.data().getMaterial().isOccluding() ? 0 : 1));
      // Gravity blocks (sand) go last and without physics so they stay where the plan puts them.
      list.sort(Comparator.comparingInt(e -> e.data().getMaterial().hasGravity() ? 1 : 0));
      for (Entry e : list) { Block b = w.getBlockAt(e.x(), e.y(), e.z()); if (b.getType().isAir()) { b.setBlockData(e.data(), !e.data().getMaterial().hasGravity()); count.incrementAndGet(); } }
     }
     done.complete(null);
    } catch (Throwable ex) { done.completeExceptionally(ex); }
   })).exceptionally(ex -> { done.completeExceptionally(ex); return null; });
  }
  return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).thenApply(v -> count.get());
 }

 /** Floating text: lines "x y z scale text" (& colour codes). Tagged so unlabels removes exactly these. */
 private void labels(World w, Path file) throws Exception {
  List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8); AtomicInteger made = new AtomicInteger();
  List<CompletableFuture<Void>> all = new ArrayList<>();
  for (String line : lines) {
   if (line.isBlank()) continue; String[] p = line.trim().split(" ", 5);
   org.bukkit.Location at = new org.bukkit.Location(w, Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
   float scale = Float.parseFloat(p[3]); var text = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().deserialize(p[4]);
   CompletableFuture<Void> done = new CompletableFuture<>(); all.add(done);
   w.getChunkAtAsync(at).thenAccept(c -> Bukkit.getRegionScheduler().run(this, at, t -> {
    w.spawn(at, org.bukkit.entity.TextDisplay.class, d -> { d.text(text); d.setBillboard(org.bukkit.entity.Display.Billboard.CENTER); d.setShadowed(true); d.setSeeThrough(false);
     d.setBackgroundColor(org.bukkit.Color.fromARGB(90, 0, 0, 0)); d.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.Quaternionf(), new org.joml.Vector3f(scale, scale, scale), new org.joml.Quaternionf()));
     d.setPersistent(true); d.addScoreboardTag("lumina-managed-logo"); /* 1.2: the hub's HubProtection only lets tagged entities spawn */ d.getPersistentDataContainer().set(labelKey, org.bukkit.persistence.PersistentDataType.STRING, "1"); });
    made.incrementAndGet(); done.complete(null);
   }));
  }
  CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).whenComplete((v, e) -> getLogger().info("LOBBYBUILD_LABELS spawned=" + made.get() + "/" + all.size() + (e == null ? "" : " err=" + e)));
 }

 /** 1.2: loads every chunk within r chunks of (cx,cz) first, so labels in unloaded chunks are removed too. */
 private void unlabels(World w, int cx, int cz, int r) {
  AtomicInteger removed = new AtomicInteger(); List<CompletableFuture<Void>> all = new ArrayList<>();
  for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) {
   int fx = x, fz = z; CompletableFuture<Void> done = new CompletableFuture<>(); all.add(done);
   w.getChunkAtAsync(fx, fz, false).thenAccept(c -> { if (c == null) { done.complete(null); return; }
    Bukkit.getRegionScheduler().run(this, w, fx, fz, t -> { for (var e : c.getEntities()) if (e.getPersistentDataContainer().has(labelKey)) { e.remove(); removed.incrementAndGet(); } done.complete(null); }); });
  }
  CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).whenComplete((v, e) -> getLogger().info("LOBBYBUILD_UNLABELED removed=" + removed.get() + (e == null ? "" : " err=" + e)));
 }

 /**
  * 1.2 (2026-10-30) replace mode for the ground-level Game City. Plan lines "x y z blockdata expected_material" in world
  * coordinates. recheck: counts cells whose current material differs from expected (drift since the plan was made).
  * rebuild: refuses unless that count is 0, writes before-<plan> (exact previous block data) BEFORE changing anything, then sets
  * every cell without physics. restore: puts the before-<plan> data back on cells that still hold what rebuild placed.
  */
 private void rebuild(World w, Path dir, String name, boolean apply) throws Exception {
  record Cell(int x, int y, int z, BlockData data, Material expected) {}
  List<Cell> plan = new ArrayList<>();
  for (String line : Files.readAllLines(dir.resolve(name), StandardCharsets.UTF_8)) {
   if (line.isBlank()) continue; String[] p = line.trim().split(" ");
   if (p.length != 5) throw new IllegalArgumentException("bad line " + line);
   Material exp = Material.matchMaterial(p[4]); if (exp == null) throw new IllegalArgumentException("material " + p[4]);
   int y = Integer.parseInt(p[1]); if (y < w.getMinHeight() || y >= w.getMaxHeight()) throw new IllegalArgumentException("height " + y);
   plan.add(new Cell(Integer.parseInt(p[0]), y, Integer.parseInt(p[2]), Bukkit.createBlockData("minecraft:" + p[3]), exp));
  }
  Map<Long, List<Cell>> byChunk = new HashMap<>();
  for (Cell c : plan) byChunk.computeIfAbsent(((long) (c.x() >> 4) << 32) ^ ((c.z() >> 4) & 0xffffffffL), k -> new ArrayList<>()).add(c);
  busy = true;
  Map<Cell, String> before = new ConcurrentHashMap<>(); AtomicInteger drift = new AtomicInteger(); List<String> samples = Collections.synchronizedList(new ArrayList<>());
  forChunks(w, byChunk, list -> { for (Cell c : list) { Block b = w.getBlockAt(c.x(), c.y(), c.z()); if (b.getType() != c.expected()) { drift.incrementAndGet(); if (samples.size() < 8) samples.add(c.x() + "," + c.y() + "," + c.z() + "=" + b.getType() + "!=" + c.expected()); } before.put(c, b.getBlockData().getAsString()); } })
   .thenCompose(v -> {
    getLogger().info("LOBBYBUILD_RECHECK plan=" + name + " cells=" + plan.size() + " drift=" + drift.get() + (samples.isEmpty() ? "" : " e.g. " + samples));
    if (!apply || drift.get() > 0) return CompletableFuture.completedFuture(-1);
    try { List<String> out = new ArrayList<>(); for (Cell c : plan) out.add(c.x() + " " + c.y() + " " + c.z() + " " + before.get(c) + " " + c.data().getMaterial().name()); Files.write(dir.resolve("before-" + name), out, StandardCharsets.UTF_8); }
    catch (Exception ex) { return CompletableFuture.failedFuture(ex); }
    AtomicInteger set = new AtomicInteger();
    return forChunks(w, byChunk, list -> { for (Cell c : list) { w.getBlockAt(c.x(), c.y(), c.z()).setBlockData(c.data(), false); set.incrementAndGet(); } }).thenApply(x -> set.get());
   }).whenComplete((n, err) -> { busy = false; if (err != null) getLogger().severe("LOBBYBUILD_FAILED " + err); else if (n >= 0) getLogger().info("LOBBYBUILD_REBUILT plan=" + name + " set=" + n + "/" + plan.size() + " before=before-" + name); });
 }

 private void restore(World w, Path dir, String name) throws Exception {
  record Back(int x, int y, int z, BlockData data, Material placed) {}
  List<Back> list = new ArrayList<>();
  for (String line : Files.readAllLines(dir.resolve("before-" + name), StandardCharsets.UTF_8)) { if (line.isBlank()) continue; String[] p = line.split(" "); list.add(new Back(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), Bukkit.createBlockData(p[3]), Material.valueOf(p[4]))); }
  Map<Long, List<Back>> byChunk = new HashMap<>();
  for (Back b : list) byChunk.computeIfAbsent(((long) (b.x() >> 4) << 32) ^ ((b.z() >> 4) & 0xffffffffL), k -> new ArrayList<>()).add(b);
  busy = true; AtomicInteger done = new AtomicInteger(), skipped = new AtomicInteger();
  forChunks(w, byChunk, part -> { for (Back b : part) { Block at = w.getBlockAt(b.x(), b.y(), b.z()); if (at.getType() == b.placed()) { at.setBlockData(b.data(), false); done.incrementAndGet(); } else skipped.incrementAndGet(); } })
   .whenComplete((v, err) -> { busy = false; getLogger().info("LOBBYBUILD_RESTORED plan=" + name + " restored=" + done.get() + " skipped=" + skipped.get() + (err == null ? "" : " err=" + err)); });
 }

 private <T> CompletableFuture<Void> forChunks(World w, Map<Long, List<T>> byChunk, java.util.function.Consumer<List<T>> work) {
  List<CompletableFuture<Void>> all = new ArrayList<>();
  for (Map.Entry<Long, List<T>> e : byChunk.entrySet()) {
   int cx = (int) (e.getKey() >> 32), cz = (int) (long) e.getKey(); CompletableFuture<Void> done = new CompletableFuture<>(); all.add(done);
   w.getChunkAtAsync(cx, cz, true).thenAccept(chunk -> Bukkit.getRegionScheduler().run(this, w, cx, cz, t -> { try { work.accept(e.getValue()); done.complete(null); } catch (Throwable ex) { done.completeExceptionally(ex); } }))
    .exceptionally(ex -> { done.completeExceptionally(ex); return null; });
  }
  return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new));
 }

 /** Clears only positions this builder placed and that still hold the block it placed. */
 private void undo(CommandSender s, World w, Path placed) throws Exception {
  List<Entry> plan = new ArrayList<>(); Map<String, Material> mat = new HashMap<>();
  for (String line : Files.readAllLines(placed, StandardCharsets.UTF_8)) { String[] p = line.split(" "); int x = Integer.parseInt(p[0]), y = Integer.parseInt(p[1]), z = Integer.parseInt(p[2]); plan.add(new Entry(x, y, z, Bukkit.createBlockData(Material.AIR))); mat.put(x + "," + y + "," + z, Material.valueOf(p[3])); }
  Map<Long, List<Entry>> byChunk = new HashMap<>(); AtomicInteger cleared = new AtomicInteger(); List<CompletableFuture<Void>> all = new ArrayList<>();
  for (Entry e : plan) byChunk.computeIfAbsent(((long) (e.x() >> 4) << 32) ^ ((e.z() >> 4) & 0xffffffffL), k -> new ArrayList<>()).add(e);
  busy = true;
  for (List<Entry> list : byChunk.values()) {
   int cx = list.get(0).x() >> 4, cz = list.get(0).z() >> 4; CompletableFuture<Void> done = new CompletableFuture<>(); all.add(done);
   w.getChunkAtAsync(cx, cz, true).thenAccept(chunk -> Bukkit.getRegionScheduler().run(this, w, cx, cz, t -> {
    for (Entry e : list) { Block b = w.getBlockAt(e.x(), e.y(), e.z()); if (b.getType() == mat.get(e.x() + "," + e.y() + "," + e.z())) { b.setType(Material.AIR, false); cleared.incrementAndGet(); } }
    done.complete(null);
   }));
  }
  CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> { busy = false; getLogger().info("LOBBYBUILD_UNDONE cleared=" + cleared.get() + "/" + plan.size() + (err == null ? "" : " err=" + err)); });
 }
}
