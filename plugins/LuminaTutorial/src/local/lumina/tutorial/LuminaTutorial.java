package local.lumina.tutorial;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.map.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.bukkit.Material.*;

/**
 * LuminaTutorial 1.0.0 (2026-11-29:
 *  1) A straight, fully enclosed corridor in the sky above the lobby city (y 100, x -46..46). Five stations: picture cards (3x2
 *     maps) on one wall, sentences on signs on the other, then a quiz window (chest window: works on Java and Bedrock).
 *     A wrong answer sends the player back to the start of that station (only that explanation is shown again); the last right
 *     answer finishes the tutorial: welcome title, back to the lobby spawn. Nobody is trapped: /tutorial skip (operators and
 *     anybody who finished once), /tutorial restart, and an automatic release after 25 minutes.
 *  2) Only players whose FIRST EVER lobby join this is (hasPlayedBefore false) are sent in; everybody can walk it again with
 *     /tutorial (alias /튜토리얼, /tutorial for Bedrock).
 *  3) One-time clean-up of the removed lobby market (lawn lot x -80..-36, z -20..3 back to grass and trees, labels and frames
 *     removed). Flag in the world data, runs once.
 * The lobby protection (LuminaNetwork HubProtection) cancels every entity spawn without the tag lumina-managed-npc: ours carry it.
 */
public final class LuminaTutorial extends JavaPlugin implements Listener {
    // 1.1.0 layout (12-01): ONE open sky walkway along +x (no cell walls). Per station k: a double-sided picture panel floats in the
    // middle of the path (invisible frames on both sides of an invisible barrier column, bottom edge at head height so players walk under it), then a red quiz strip on the floor.
    // A right answer just lets the player walk on; a wrong one sends the player back to the start of the same station.
    static final int XA = -12, SP = 24, HW = 4, N = 6, PX0 = 4, QX0 = 18, STEP = SP;
    static int px(int k) { return PX0 + SP * k; }          // west frame column of the panel (barrier at px+1, east frame at px+2)
    static int qx(int k) { return QX0 + SP * k; }          // quiz strip
    static int xEnd() { return qx(N - 1) + 4; }
    static final int BUILD = 6;
    private World w; private int y0;
    private final Set<UUID> done = ConcurrentHashMap.newKeySet();
    private final Map<UUID, int[]> stage = new ConcurrentHashMap<>();       // [stage, minutesLeft]
    private final Map<UUID, Long> since = new ConcurrentHashMap<>();
    private final Map<UUID, Long> quizAt = new ConcurrentHashMap<>();
    private NamespacedKey builtKey, marketKey;
    private Path doneFile;

    record Q(String q, String[] a, int ok, String why) {}
    static final Q[] QUIZ = {
            new Q("새로 온 친구를 만나면?", new String[]{"쫓아내요", "도와줘요", "아이템을 달라고 해요", "나이를 물어봐요"}, 1, "새로 온 친구는 도와주는 거예요."),
            new Q("처음 만난 친구를 부를 때는?", new String[]{"실명을 물어봐요", "나이를 물어봐요", "닉네임으로 불러요", "학교를 물어봐요"}, 2, "서로 닉네임으로 불러요. 실명·나이·학교는 묻지 않아요."),
            new Q("서버 메뉴를 여는 명령어는?", new String[]{"/spawn", "/menu", "/kill", "/exit"}, 1, "/menu 를 치면 메뉴가 열려요."),
            new Q("집을 저장하려면?", new String[]{"바닥에 표지판을 세워요", "서버 메뉴의 '집 위치 저장'", "친구에게 부탁해요", "저장 안 돼요"}, 1, "서버 메뉴의 '집 위치 저장'을 눌러요."),
            new Q("플레이어끼리 물건을 거래하는 곳은?", new String[]{"상점", "은행", "거래 (/market)", "환전"}, 2, "유저 거래는 /market (메뉴의 '거래')예요."),
            new Q("채팅으로 계좌를 알려 주며 후원하라는 사람은?", new String[]{"운영진이에요", "사칭이에요", "친한 친구예요", "믿어도 돼요"}, 1, "후원은 웹에서만 해요. 계좌를 말하는 사람은 사칭이에요."),
    };
    static final String[][] SIGNS = {   // 3 signs per station, 4 lines each (about 9 Korean characters per line)
            {"루미나에", "오신 걸", "환영해요", ""}, {"서로 존중하고", "욕설 · 괴롭힘", "개인정보 묻기는", "하지 않아요"}, {"처음 온 친구는", "48시간 동안", "공격받지 않아요", "도와 주세요"},
            {"서버 메뉴", "/menu", "를 쳐 보세요", ""}, {"집 · 상점 · 은행", "거래 · 납품이", "모두 한곳에", "있어요"}, {"메뉴가 안 열리면", "채팅창에", "/menu", "를 입력해요"},
            {"집 위치 저장", "집으로 돌아가기", "메뉴에서", "누르면 돼요"}, {"친구에게", "이동 요청도", "메뉴에서", "보낼 수 있어요"}, {"전투 중에는", "이동 · 거래가", "잠시", "막혀요"},
            {"루미는", "서버 돈이에요", "상점에서 쓰고", "벌어요"}, {"플레이어끼리는", "거래 /market", "으로 사고", "팔아요"}, {"하루 판매 한도가", "있어요", "여러 계정으로", "우회 금지"},
            {"후원은 웹에서만", "해요", "게임 채팅의", "계좌는 사칭", ""}, {"핵 · 매크로 ·", "자동 채굴은", "제재 대상이에요", ""}, {"이상한 사람은", "디스코드에서", "운영진에게", "알려 주세요"},
    };

    @Override public void onEnable() {
        saveDefaultConfig();
        for (String kind : new String[]{"a", "d"}) for (int k = 1; k <= N; k++) for (int r = 0; r < 2; r++) for (int c = 0; c < 3; c++) { String n = "cards/" + kind + k + "_" + r + c + ".png"; saveResource(n, true); }
        w = Bukkit.getWorld(getConfig().getString("world", "hubworld")); if (w == null) w = Bukkit.getWorlds().get(0);
        y0 = getConfig().getInt("y", 100);
        builtKey = new NamespacedKey(this, "built"); marketKey = new NamespacedKey(this, "market-removed");
        doneFile = getDataFolder().toPath().resolve("done.txt");
        try { Files.createDirectories(getDataFolder().toPath()); if (Files.exists(doneFile)) for (String l : Files.readAllLines(doneFile)) try { done.add(UUID.fromString(l.trim())); } catch (Exception ignored) {} } catch (Exception ex) { getLogger().warning("done.txt: " + ex); }
        introInit();
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getGlobalRegionScheduler().runDelayed(this, t -> setup(), 40);
        Bukkit.getGlobalRegionScheduler().runDelayed(this, t -> { try { logo(); } catch (Exception ex) { introOn = false; getLogger().warning("INTRO off: " + ex); } }, 200);
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(this, t -> releaseTick(), 1200, 1200);
        getLogger().info("TUTORIAL 1.2.0 on: world=" + w.getName() + " y=" + y0 + " done=" + done.size());
    }

    // ------------------------------------------------------------------ build

    private void setup() {
        World ww = w; int want = BUILD;   // 3 (1.0.1): unified picture cards instead of signs; the number lives in the code, an old config.yml keeps the previous one
        Integer have = ww.getPersistentDataContainer().get(builtKey, PersistentDataType.INTEGER);
        tickets(() -> {
            if (have == null || have < want) {
                getLogger().info("TUTORIAL building corridor v" + want);
                build(() -> Bukkit.getGlobalRegionScheduler().execute(this, () -> { ww.getPersistentDataContainer().set(builtKey, PersistentDataType.INTEGER, want); getLogger().info("TUTORIAL corridor built v" + want); decorate(); }));
            } else decorate();
        });
        if (ww.getPersistentDataContainer().get(marketKey, PersistentDataType.INTEGER) == null && getConfig().getBoolean("remove-market", true)) removeMarket();
    }

    private void tickets(Runnable after) {
        List<int[]> cs = new ArrayList<>();
        for (int cx = Math.floorDiv(XA - 2, 16); cx <= Math.floorDiv(xEnd() + 2, 16); cx++) for (int cz = Math.floorDiv(-HW - 2, 16); cz <= Math.floorDiv(40, 16); cz++) cs.add(new int[]{cx, cz});
        AtomicInteger left = new AtomicInteger(cs.size());
        for (int[] c : cs) Bukkit.getRegionScheduler().execute(this, w, c[0], c[1], () -> { w.addPluginChunkTicket(c[0], c[1], this); w.getChunkAt(c[0], c[1]); if (left.decrementAndGet() == 0) Bukkit.getGlobalRegionScheduler().runDelayed(this, t -> after.run(), 40); });
    }

    private final Map<Long, List<Object[]>> ops = new HashMap<>();
    private final Map<Material, BlockData> cache = new HashMap<>();
    private BlockData d(Material m) { return cache.computeIfAbsent(m, Material::createBlockData); }
    private void set(int x, int y, int z, Material m) { set(x, y, z, d(m)); }
    private void set(int x, int y, int z, BlockData b) { ops.computeIfAbsent((((long) (x >> 4)) << 32) ^ ((z >> 4) & 0xffffffffL), k -> new ArrayList<>()).add(new Object[]{x, y, z, b}); }
    private void run(Runnable done) {
        AtomicInteger left = new AtomicInteger(ops.size());
        if (ops.isEmpty()) { done.run(); return; }
        for (var e : ops.entrySet()) {
            int cx = (int) (e.getKey() >> 32), cz = (int) (long) e.getKey(); List<Object[]> list = e.getValue();
            Bukkit.getRegionScheduler().execute(this, w, cx, cz, () -> { w.getChunkAt(cx, cz); for (Object[] o : list) w.getBlockAt((int) o[0], (int) o[1], (int) o[2]).setBlockData((BlockData) o[3], false); if (left.decrementAndGet() == 0) done.run(); });
        }
        ops.clear();
    }

    /** Removes every tutorial frame (old wall cards of v4 included) before the new layout is built. */
    private void clearFrames(Runnable after) {
        List<int[]> cs = new ArrayList<>();
        for (int cx = Math.floorDiv(XA - 2, 16); cx <= Math.floorDiv(xEnd() + 2, 16); cx++) for (int cz = Math.floorDiv(-HW - 2, 16); cz <= Math.floorDiv(40, 16); cz++) cs.add(new int[]{cx, cz});
        AtomicInteger left = new AtomicInteger(cs.size());
        for (int[] c : cs) Bukkit.getRegionScheduler().execute(this, w, c[0], c[1], () -> {
            for (Entity e : w.getChunkAt(c[0], c[1]).getEntities()) if (e instanceof ItemFrame && e.getScoreboardTags().stream().anyMatch(t -> t.startsWith("lumina-tutorial-"))) e.remove();
            if (left.decrementAndGet() == 0) Bukkit.getGlobalRegionScheduler().execute(this, after);
        });
    }

    private void build(Runnable done) {
        clearFrames(() -> {
            // 1) wipe the old five-cell block (x -13..13, z -3..35) and the whole new volume
            for (int x = XA - 1; x <= xEnd() + 1; x++) for (int z = -HW - 1; z <= 36; z++) for (int y = y0; y <= y0 + 6; y++) {
                boolean strip = Math.abs(z) <= HW + 1;
                if (!strip && (x > 13 || z < 0)) continue;     // outside the walkway only the old cell block is cleared
                set(x, y, z, AIR);
            }
            // 2) floor, lights, quiz strips, invisible side rails
            for (int x = XA; x <= xEnd(); x++) {
                for (int z = -HW; z <= HW; z++) set(x, y0, z, Math.abs(z) == HW ? POLISHED_ANDESITE : (Math.abs(z) <= 1 && x % 4 == 0 ? SEA_LANTERN : SMOOTH_QUARTZ));
                for (int z = -1; z <= 1; z++) set(x, y0 + 1, z, (z + x) % 2 == 0 ? LIGHT_BLUE_CARPET : CYAN_CARPET);
                for (int y = y0 + 1; y <= y0 + 3; y++) { set(x, y, -HW - 1, BARRIER); set(x, y, HW + 1, BARRIER); }
                if (x % 12 == 0) for (int sgn = -1; sgn <= 1; sgn += 2) { set(x, y0 + 1, sgn * HW, QUARTZ_PILLAR); set(x, y0 + 2, sgn * HW, QUARTZ_PILLAR); set(x, y0 + 3, sgn * HW, QUARTZ_PILLAR); set(x, y0 + 4, sgn * HW, SEA_LANTERN); }
            }
            for (int y = y0 + 1; y <= y0 + 3; y++) for (int z = -HW - 1; z <= HW + 1; z++) { set(XA - 1, y, z, BARRIER); set(xEnd() + 1, y, z, BARRIER); }
            for (int k = 0; k < N; k++) {
                for (int z = -HW; z <= HW; z++) { set(qx(k), y0, z, RED_CONCRETE); set(qx(k), y0 + 3, z, z % 2 == 0 ? RED_STAINED_GLASS : MAGENTA_STAINED_GLASS); }
                for (int sgn = -1; sgn <= 1; sgn += 2) { set(qx(k), y0 + 1, sgn * HW, QUARTZ_PILLAR); set(qx(k), y0 + 2, sgn * HW, QUARTZ_PILLAR); }
                for (int dx = 0; dx <= 2; dx++) for (int z = -1; z <= 1; z++) set(px(k) + dx, y0, z, dx == 1 ? SEA_LANTERN : SMOOTH_QUARTZ);   // light under the panel
                for (int z = -1; z <= 1; z++) for (int y = y0 + 3; y <= y0 + 4; y++) set(px(k) + 1, y, z, BARRIER);                             // invisible support column
            }
            run(done);
        });
    }

    private void decorate() {
        for (int k = 0; k < N; k++) { int kk = k; Location c = new Location(w, px(k) + 1, y0 + 3, 0); Bukkit.getRegionScheduler().execute(this, c, () -> station(kk)); }
    }

    private void station(int k) {
        for (var e : w.getNearbyEntitiesByType(ItemFrame.class, new Location(w, px(k) + 1, y0 + 3.5, 0), 6)) if (e.getScoreboardTags().contains("lumina-tutorial-" + k)) e.remove();
        panel("a", k, px(k), BlockFace.WEST, false);          // west face (seen when walking in): main picture card
        panel("d", k, px(k) + 2, BlockFace.EAST, true);       // east face (seen from behind): detail card, same style
    }

    private void panel(String kind, int k, int x, BlockFace facing, boolean mirrored) {   // 3 columns on z -1..1; seen from the east the columns run the other way
        int[] ids = mapIds(kind, k + 0);
        for (int r = 0; r < 2; r++) for (int c = 0; c < 3; c++) {
            Location fl = new Location(w, x, y0 + 4 - r, -1 + (mirrored ? 2 - c : c));
            Block b = fl.getBlock(); b.setType(AIR);
            ItemFrame f = w.spawn(fl, ItemFrame.class, fr -> { fr.setFacingDirection(facing, true); fr.setFixed(true); fr.setVisible(false); fr.setInvulnerable(true); fr.setPersistent(true); fr.addScoreboardTag("lumina-managed-npc"); fr.addScoreboardTag("lumina-tutorial-" + k); });
            ItemStack m = new ItemStack(Material.FILLED_MAP); org.bukkit.inventory.meta.MapMeta mm = (org.bukkit.inventory.meta.MapMeta) m.getItemMeta();
            MapView mv = ids[r * 3 + c] >= 0 ? Bukkit.getMap(ids[r * 3 + c]) : null; if (mv != null) { mm.setMapView(mv); m.setItemMeta(mm); f.setItem(m, false); }
        }
    }

    private void sign(int x, int y, int z, BlockFace facing, String[] lines) {
        Block b = w.getBlockAt(x, y, z);
        b.setBlockData(Bukkit.createBlockData(Material.OAK_WALL_SIGN, "[facing=" + facing.name().toLowerCase() + "]"), false);
        if (b.getState() instanceof Sign s) {
            Side side = Side.FRONT;
            for (int i = 0; i < 4; i++) s.getSide(side).line(i, Component.text(i < lines.length ? lines[i] : "", i == 0 ? NamedTextColor.DARK_PURPLE : NamedTextColor.BLACK));
            s.setWaxed(true); s.update(false, false);
        }
    }

    /** Map ids per station (6 tiles), made once from cards/ and kept in maps.yml; renderers are re-attached every start. */
    private int[] mapIds(String kind, int k) {
        int[] ids = new int[6]; Arrays.fill(ids, -1);
        File mf = new File(getDataFolder(), "maps.yml"); org.bukkit.configuration.file.YamlConfiguration y = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(mf);
        try {
            for (int r = 0; r < 2; r++) for (int c = 0; c < 3; c++) {
                String key = kind + (k + 1) + "_" + r + c; File img = new File(getDataFolder(), "cards/" + key + ".png");
                if (!img.exists()) continue;
                BufferedImage bi = ImageIO.read(img); MapView mv = null;
                if (y.contains(key)) mv = Bukkit.getMap(y.getInt(key));
                if (mv == null) { mv = Bukkit.createMap(w); y.set(key, mv.getId()); }
                for (MapRenderer old : new ArrayList<>(mv.getRenderers())) mv.removeRenderer(old);
                mv.setScale(MapView.Scale.CLOSEST); mv.setTrackingPosition(false); mv.setUnlimitedTracking(false);
                mv.addRenderer(new MapRenderer(false) { boolean drawn; @Override public void render(MapView m, MapCanvas cv, Player p) { if (drawn) return; cv.drawImage(0, 0, bi); drawn = true; } });
                ids[r * 3 + c] = mv.getId();
            }
            y.save(mf);
        } catch (Exception ex) { getLogger().warning("TUTORIAL maps station " + (k + 1) + ": " + ex); }
        return ids;
    }

    // ------------------------------------------------------------------ one-time market clean-up

    private void removeMarket() {
        getLogger().info("TUTORIAL removing the lobby market lot");
        int f = getConfig().getInt("market-ground-y", -61);
        List<int[]> cs = new ArrayList<>();
        for (int cx = Math.floorDiv(-80, 16); cx <= Math.floorDiv(-36, 16); cx++) for (int cz = Math.floorDiv(-20, 16); cz <= Math.floorDiv(3, 16); cz++) cs.add(new int[]{cx, cz});
        AtomicInteger left = new AtomicInteger(cs.size());
        for (int[] c : cs) Bukkit.getRegionScheduler().execute(this, w, c[0], c[1], () -> {
            Chunk ch = w.getChunkAt(c[0], c[1]);
            for (Entity e : ch.getEntities()) if (e.getScoreboardTags().stream().anyMatch(t -> t.startsWith("lumina-market"))) e.remove();
            for (int x = Math.max(-80, c[0] * 16); x <= Math.min(-36, c[0] * 16 + 15); x++) for (int z = Math.max(-20, c[1] * 16); z <= Math.min(3, c[1] * 16 + 15); z++) {
                for (int y = f + 1; y <= f + 14; y++) w.getBlockAt(x, y, z).setType(AIR, false);
                w.getBlockAt(x, f, z).setType(GRASS_BLOCK, false); w.getBlockAt(x, f - 1, z).setType(DIRT, false);
            }
            if (left.decrementAndGet() == 0) Bukkit.getGlobalRegionScheduler().execute(this, () -> { trees(f); archSigns(f); w.getPersistentDataContainer().set(marketKey, PersistentDataType.INTEGER, 1); getLogger().info("TUTORIAL market lot removed"); });
        });
    }

    /** The market's quartz arches stood at x -80 / -36 with a sign one block outside (x -81 / -35, y ground+7, z -9). */
    private void archSigns(int f) {
        for (int x : new int[]{-81, -35}) Bukkit.getRegionScheduler().execute(this, w, x >> 4, -9 >> 4, () -> { Block b = w.getBlockAt(x, f + 7, -9); if (b.getType().name().contains("SIGN")) b.setType(AIR, false); });
    }

    private void trees(int f) {
        int[][] at = {{-72, -14}, {-60, -3}, {-48, -14}, {-40, 0}, {-66, 0}};
        for (int[] p : at) Bukkit.getRegionScheduler().execute(this, w, p[0] >> 4, p[1] >> 4, () -> {
            for (int y = 1; y <= 4; y++) w.getBlockAt(p[0], f + y, p[1]).setType(CHERRY_LOG, false);
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = 3; dy <= 6; dy++) {
                if (Math.abs(dx) + Math.abs(dz) + Math.abs(dy - 5) > 3) continue; Block b = w.getBlockAt(p[0] + dx, f + dy, p[1] + dz); if (b.getType().isAir()) b.setBlockData(Bukkit.createBlockData("minecraft:cherry_leaves[persistent=true]"), false); }
        });
    }

    // ------------------------------------------------------------------ flow

    private Location start(int k) { int kk = Math.max(0, Math.min(k, N - 1)); return new Location(w, (kk == 0 ? -9 : qx(kk - 1) + 3) + 0.5, y0 + 1, 0.5, -90, 0); }
    private Location lobby() { Location s = w.getSpawnLocation(); return s.clone().add(0.5, 0, 0.5); }
    private boolean in(Player p) { return stage.containsKey(p.getUniqueId()); }

    private void begin(Player p) {
        stage.put(p.getUniqueId(), new int[]{0, 25}); since.put(p.getUniqueId(), System.currentTimeMillis());
        p.teleportAsync(start(0)).thenRun(() -> p.getScheduler().run(this, t -> { p.setGameMode(GameMode.ADVENTURE); p.sendMessage(Component.text("[튜토리얼] 앞으로 쭉 걸어가며 가운데 떠 있는 그림을 읽어 보세요. 그림 뒤쪽에도 자세한 설명이 있어요. 빨간 줄을 밟으면 문제가 나와요.", NamedTextColor.GOLD)); p.showTitle(Title.title(Component.text("루미나에 오신 걸 환영해요", NamedTextColor.LIGHT_PURPLE), Component.text("앞으로 걸어가며 읽어 보세요"))); }, null));
    }

    @EventHandler public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer(); UUID id = p.getUniqueId();
        // 1.2.0: a player who saw the intro but left before finishing the tutorial is sent back into the tutorial (no second intro)
        boolean resume = seen.contains(id) && !done.contains(id);
        if ((p.hasPlayedBefore() && !resume) || done.contains(id) || p.isOp() || stage.containsKey(id) || intro.containsKey(id)) return;
        if (!getConfig().getBoolean("enabled", true)) return;
        boolean showIntro = introOn && logoReady && !seen.contains(id);
        p.getScheduler().runDelayed(this, t -> { if (p.isOnline() && !done.contains(id)) { if (showIntro) intro(p, true); else begin(p); } }, null, showIntro ? 40 : 30);
    }

    @EventHandler public void quit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId(); quizAt.remove(id);
        if (intro.remove(id) != null) e.getPlayer().removePotionEffect(org.bukkit.potion.PotionEffectType.SLOW_FALLING);
    }

    // ------------------------------------------------------------------ first-join intro (1.2.0)
    // 12-05: first-time players only, they fall from the sky onto the Lumina logo, once, Bedrock included, no forms.
    // The official logo (lumina-logo.png, the same file LuminaNetwork uses) is laid out in blocks as a floating platform west of the
    // tutorial corridor. A new player starts high above it looking straight down, falls slowly (Slow Falling: works the same on
    // Bedrock through Geyser), sees a title, lands on the logo (fireworks, sound), then walks the normal tutorial. Shown once per
    // player (seen.txt). Bedrock: no forms, no client-side camera tricks, only teleport / potion / title / particles / sounds /
    // particle fireworks, which Geyser translates. A timeout snaps a player who is still loading terrain onto the logo.
    static final int LOGO_VER = 1, LOGO_COLS = 96, LOGO_MARGIN = 3;
    private volatile boolean introOn, logoReady; private int lx, ly, lz, lh, introMax; private byte[][] grid;
    private NamespacedKey logoKey; private Path seenFile;
    private final Set<UUID> seen = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> intro = new ConcurrentHashMap<>();

    /** 0 = background (white), 1 = letters (dark), 2 = gold line. Rows run top to bottom of the picture. */
    static byte[][] logoGrid(BufferedImage img, int cols, int margin) {
        int W = img.getWidth(), H = img.getHeight(), x0 = W, y0 = H, x1 = -1, y1 = -1;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { int c = img.getRGB(x, y); if (lum(c) < 200 || gold(c)) { x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); } }
        if (x1 < 0) throw new IllegalStateException("empty logo");
        double s = (x1 - x0 + 1) / (double) cols; int rows = (int) Math.ceil((y1 - y0 + 1) / s);
        byte[][] g = new byte[rows + 2 * margin][cols + 2 * margin];
        for (int r = 0; r < rows; r++) for (int c = 0; c < cols; c++) {
            int ax = x0 + (int) (c * s), bx = Math.min(W, x0 + (int) ((c + 1) * s)), ay = y0 + (int) (r * s), by = Math.min(H, y0 + (int) ((r + 1) * s));
            int dark = 0, gd = 0, all = 0;
            for (int y = ay; y < by; y++) for (int x = ax; x < bx; x++) { int px = img.getRGB(x, y); all++; if (gold(px)) gd++; else if (lum(px) < 128) dark++; }
            if (all == 0) continue;
            g[r + margin][c + margin] = (byte) (gd * 6 >= all ? 2 : dark * 100 >= all * 38 ? 1 : 0);
        }
        // The small Korean "루미나" under the gold line is too thin to survive at this scale: keep the picture down to the line,
        // then draw the three syllables with hand-made block glyphs (10 rows high), centred.
        int line = -1; for (int r = 0; r < g.length; r++) for (byte v : g[r]) if (v == 2) line = r;
        if (line < 0) return g;
        int top = line + 4, gh = HANGUL[0].length, gw = HANGUL[0][0].length(), gap = 5, total = HANGUL.length * gw + (HANGUL.length - 1) * gap;
        byte[][] out = new byte[top + gh + margin + 1][g[0].length];
        for (int r = 0; r <= line + 1; r++) out[r] = g[r].clone();
        int left = (g[0].length - total) / 2;
        for (int k = 0; k < HANGUL.length; k++) for (int r = 0; r < gh; r++) for (int c = 0; c < gw; c++) if (HANGUL[k][r].charAt(c) == '#') out[top + r][left + k * (gw + gap) + c] = 1;
        return out;
    }
    static final String[][] HANGUL = {
            {"#########", "........#", "........#", "#########", "#........", "#########", ".........", "#########", "....#....", "....#...."},   // 루
            {"######..#", "#....#..#", "#....#..#", "#....#..#", "#....#..#", "######..#", "........#", "........#", "........#", "........#"},   // 미
            {"#.....#..", "#.....#..", "#.....#..", "#.....###", "#.....#..", "#.....#..", "#####.#..", "......#..", "......#..", "......#.."},   // 나
    };
    static int lum(int c) { return (((c >> 16) & 255) * 30 + ((c >> 8) & 255) * 59 + (c & 255) * 11) / 100; }
    static boolean gold(int c) { int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255; return r > 140 && g > 95 && b < 120 && r - b > 60; }

    private void introInit() {
        introOn = false;
        try {
            if (!getConfig().getBoolean("intro.enabled", true)) { getLogger().info("INTRO off (config)"); return; }
            lx = getConfig().getInt("intro.x", -75); ly = getConfig().getInt("intro.y", 100); lz = getConfig().getInt("intro.z", 0);
            lh = Math.max(15, Math.min(120, getConfig().getInt("intro.height", 45))); introMax = 20 * Math.max(8, Math.min(60, getConfig().getInt("intro.max-seconds", 20)));
            try (var in = getResource("lumina-logo.png")) { grid = logoGrid(ImageIO.read(in), LOGO_COLS, LOGO_MARGIN); }
            logoKey = new NamespacedKey(this, "intro-logo");
            seenFile = getDataFolder().toPath().resolve("seen.txt");
            if (Files.exists(seenFile)) for (String l : Files.readAllLines(seenFile)) try { seen.add(UUID.fromString(l.trim())); } catch (Exception ignored) {}
            introOn = true;
            getLogger().info("INTRO on: logo " + grid.length + "x" + grid[0].length + " at " + lx + "," + ly + "," + lz + " height " + lh + " seen=" + seen.size());
        } catch (Exception ex) { getLogger().warning("INTRO off: " + ex); }
    }
    private int rows() { return grid.length; } private int cols() { return grid[0].length; }
    private int bx(int r) { return lx + rows() / 2 - r; } private int bz(int c) { return lz - cols() / 2 + c; }
    private int minX() { return bx(rows() - 1); } private int maxX() { return bx(0); } private int minZ() { return bz(0); } private int maxZ() { return bz(cols() - 1); }
    private Location landing() { return new Location(w, lx + 0.5, ly + 1, lz + 0.5, -90f, 0f); }

    /** Builds the logo once (flag in the world data). Refuses, and switches the intro off, if anything already stands there. */
    private void logo() {
        if (!introOn) return;
        Integer have = w.getPersistentDataContainer().get(logoKey, PersistentDataType.INTEGER);
        List<int[]> cs = new ArrayList<>();
        for (int cx = minX() >> 4; cx <= maxX() >> 4; cx++) for (int cz = minZ() >> 4; cz <= maxZ() >> 4; cz++) cs.add(new int[]{cx, cz});
        AtomicInteger left = new AtomicInteger(cs.size()), solid = new AtomicInteger();
        for (int[] c : cs) Bukkit.getRegionScheduler().execute(this, w, c[0], c[1], () -> {
            w.addPluginChunkTicket(c[0], c[1], this); w.getChunkAt(c[0], c[1]);
            if (have == null) for (int x = Math.max(minX(), c[0] << 4); x <= Math.min(maxX(), (c[0] << 4) + 15); x++) for (int z = Math.max(minZ(), c[1] << 4); z <= Math.min(maxZ(), (c[1] << 4) + 15); z++) for (int y = ly - 1; y <= ly + lh + 3; y++) if (!w.getBlockAt(x, y, z).getType().isAir()) solid.incrementAndGet();
            if (left.decrementAndGet() == 0) Bukkit.getGlobalRegionScheduler().execute(this, () -> {
                if (have != null && have >= LOGO_VER) { logoReady = true; getLogger().info("INTRO logo ready"); return; }
                var wb = w.getWorldBorder(); if (!wb.isInside(new Location(w, minX(), ly, minZ())) || !wb.isInside(new Location(w, maxX() + 1, ly, maxZ() + 1))) { introOn = false; getLogger().warning("INTRO off: the logo would be outside the world border"); return; }
                if (solid.get() > 0) { introOn = false; getLogger().warning("INTRO off: the logo area is not empty (" + solid.get() + " blocks); set intro.x/y/z to a free place"); return; }
                placeLogo(() -> Bukkit.getGlobalRegionScheduler().execute(this, () -> { w.getPersistentDataContainer().set(logoKey, PersistentDataType.INTEGER, LOGO_VER); logoReady = true; getLogger().info("INTRO logo built v" + LOGO_VER); }));
            });
        });
    }
    private void placeLogo(Runnable done) {
        Map<Long, List<int[]>> byChunk = new HashMap<>();
        for (int r = 0; r < rows(); r++) for (int c = 0; c < cols(); c++) { int x = bx(r), z = bz(c); boolean edge = r == 0 || c == 0 || r == rows() - 1 || c == cols() - 1; byChunk.computeIfAbsent((((long) (x >> 4)) << 32) ^ ((z >> 4) & 0xffffffffL), k -> new ArrayList<>()).add(new int[]{x, z, edge ? 3 : grid[r][c]}); }
        BlockData[] kind = {WHITE_CONCRETE.createBlockData(), BLACK_CONCRETE.createBlockData(), GOLD_BLOCK.createBlockData(), SEA_LANTERN.createBlockData()};
        AtomicInteger left = new AtomicInteger(byChunk.size());
        for (var e : byChunk.entrySet()) { int cx = (int) (e.getKey() >> 32), cz = (int) (long) e.getKey(); List<int[]> list = e.getValue();
            Bukkit.getRegionScheduler().execute(this, w, cx, cz, () -> { w.getChunkAt(cx, cz); for (int[] o : list) w.getBlockAt(o[0], ly, o[1]).setBlockData(kind[o[2]], false); if (left.decrementAndGet() == 0) done.run(); }); }
    }

    private void markSeen(UUID id) { if (seen.add(id)) try { Files.writeString(seenFile, id + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND); } catch (Exception ex) { getLogger().warning("seen.txt: " + ex); } }

    /** thenTutorial=false: operator preview (/tutorial intro), ends in the lobby and is not recorded. */
    private void intro(Player p, boolean thenTutorial) {
        UUID id = p.getUniqueId(); intro.put(id, 0);
        if (thenTutorial) markSeen(id);   // recorded at the start: a player who leaves during the fall does not get it again
        Location top = new Location(w, lx + 0.5, ly + 1 + lh, lz + 0.5, -90f, 90f);   // looking straight down, top of the screen = east = top of the logo
        p.teleportAsync(top).thenRun(() -> p.getScheduler().run(this, t -> {
            p.setGameMode(GameMode.ADVENTURE); p.setFallDistance(0); p.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
            p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SLOW_FALLING, introMax + 200, 0, false, false, false));
            p.showTitle(Title.title(Component.text("LUMINA", NamedTextColor.GOLD).decorate(net.kyori.adventure.text.format.TextDecoration.BOLD), Component.text("루미나에 오신 걸 환영해요", NamedTextColor.WHITE),
                    Title.Times.times(java.time.Duration.ofMillis(600), java.time.Duration.ofMillis(4500), java.time.Duration.ofMillis(900))));
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 1.2f);
            p.getScheduler().runAtFixedRate(this, task -> introTick(p, task, thenTutorial), null, 2, 2);
        }, null));
        getLogger().info("INTRO start " + p.getName() + (thenTutorial ? "" : " (preview)"));
    }
    private void introTick(Player p, io.papermc.paper.threadedregions.scheduler.ScheduledTask task, boolean thenTutorial) {
        UUID id = p.getUniqueId(); Integer n = intro.get(id);
        if (!p.isOnline() || n == null) { task.cancel(); intro.remove(id); return; }
        n += 2; intro.put(id, n);
        Location l = p.getLocation(); p.setFallDistance(0);
        if (n % 8 == 0) p.spawnParticle(Particle.END_ROD, l.clone().add(0, -1, 0), 8, 1.2, 1.5, 1.2, 0.01);
        if (n == 70) p.sendActionBar(Component.text("아래 루미나 로고 위에 내려앉아요", NamedTextColor.AQUA));
        boolean over = l.getX() >= minX() - 1 && l.getX() <= maxX() + 2 && l.getZ() >= minZ() - 1 && l.getZ() <= maxZ() + 2;
        boolean landed = over && l.getY() <= ly + 1.3;
        if (landed || l.getY() < ly - 2 || n >= introMax || !l.getWorld().equals(w)) { task.cancel(); land(p, !landed, thenTutorial); }
    }
    private void land(Player p, boolean snap, boolean thenTutorial) {
        UUID id = p.getUniqueId();
        Runnable fx = () -> {
            p.removePotionEffect(org.bukkit.potion.PotionEffectType.SLOW_FALLING); p.setFallDistance(0);
            Location l = p.getLocation();
            p.spawnParticle(Particle.TOTEM_OF_UNDYING, l.clone().add(0, 1, 0), 60, 0.8, 1.0, 0.8, 0.35);
            p.spawnParticle(Particle.FIREWORK, l.clone().add(0, 1, 0), 40, 1.5, 0.5, 1.5, 0.1);
            p.playSound(l, Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.0f);
            p.showTitle(Title.title(Component.text("환영해요!", NamedTextColor.LIGHT_PURPLE), Component.text(thenTutorial ? "먼저 짧은 안내를 볼게요" : "미리보기 끝"),
                    Title.Times.times(java.time.Duration.ofMillis(300), java.time.Duration.ofMillis(2200), java.time.Duration.ofMillis(500))));
            int[][] spots = {{10, -12}, {10, 12}, {-8, -6}, {-8, 6}}; for (int i = 0; i < spots.length; i++) { int[] dd = spots[i]; p.getScheduler().runDelayed(this, tt -> { if (p.isOnline()) rocket(p, new Location(w, l.getX() + dd[0], ly + 9, l.getZ() + dd[1])); }, null, 4 + i * 7L); }
            p.getScheduler().runDelayed(this, t -> { intro.remove(id); if (!p.isOnline()) return; if (thenTutorial) begin(p); else p.teleportAsync(lobby()); }, null, 60);
        };
        if (snap) p.teleportAsync(landing()).thenRun(() -> p.getScheduler().run(this, t -> fx.run(), null)); else fx.run();
        getLogger().info("INTRO landed " + p.getName() + (snap ? " (moved onto the logo)" : ""));
    }
    /** Firework-like burst made of particles and sounds, sent to this player only. Real rockets are cancelled by the lobby
     *  protection (ProjectileLaunchEvent), and particles + sounds are translated by Geyser for Bedrock. */
    private void rocket(Player p, Location at) {
        p.spawnParticle(Particle.FIREWORK, at, 70, 0.2, 0.2, 0.2, 0.28);
        p.spawnParticle(Particle.TOTEM_OF_UNDYING, at, 40, 1.2, 1.2, 1.2, 0.2);
        p.spawnParticle(Particle.END_ROD, at, 20, 1.5, 1.5, 1.5, 0.05);
        p.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 1.0f, 1.0f);
        p.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.8f, 1.0f);
    }
    @EventHandler(ignoreCancelled = true) public void introDamage(org.bukkit.event.entity.EntityDamageEvent e) { if (e.getEntity() instanceof Player p && intro.containsKey(p.getUniqueId())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(PlayerMoveEvent e) {
        Player p = e.getPlayer(); int[] st = stage.get(p.getUniqueId());
        if (st == null || e.getTo() == null) return;
        Location t = e.getTo(); int k = Math.min(st[0], N - 1);
        if (t.getX() < XA || t.getX() > xEnd() || Math.abs(t.getZ()) > HW + 0.6 || t.getY() < y0 - 1 || !t.getWorld().equals(w)) { p.teleportAsync(start(k)); return; }
        if (t.getX() > qx(k) + 1.6) { p.teleportAsync(new Location(w, qx(k) - 2.5, y0 + 1, t.getZ(), -90, 0)); return; }   // the next piece opens only after the right answer
        if (t.getX() >= qx(k) - 0.4) {
            long now = System.currentTimeMillis();
            if (now - quizAt.getOrDefault(p.getUniqueId(), 0L) > 2500) { quizAt.put(p.getUniqueId(), now); int n = st[0]; p.getScheduler().runDelayed(this, x -> { if (stage.containsKey(p.getUniqueId()) && stage.get(p.getUniqueId())[0] == n) quiz(p, n); }, null, 3); }
        }
    }

    static final class QuizView implements InventoryHolder { final int n; final int[] map; QuizView(int n, int[] map) { this.n = n; this.map = map; } public Inventory getInventory() { return null; } }

    private void quiz(Player p, int n) {
        if (!in(p) || n >= QUIZ.length) return;
        Q q = QUIZ[n]; List<Integer> order = new ArrayList<>(List.of(0, 1, 2, 3)); Collections.shuffle(order);
        int[] slots = {10, 12, 14, 16}; int[] map = new int[27]; Arrays.fill(map, -1);
        Inventory inv = Bukkit.createInventory(new QuizView(n, map), 27, net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize("§3✦ §l루미나 §8| §f튜토리얼 문제 §8· §f" + (n + 1) + " / " + QUIZ.length));
        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE); ItemMeta pm = pane.getItemMeta(); pm.displayName(Component.text(" ")); pane.setItemMeta(pm); for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        ItemStack book = new ItemStack(Material.BOOK); ItemMeta bm = book.getItemMeta(); bm.displayName(Component.text(q.q(), NamedTextColor.GOLD)); book.setItemMeta(bm); inv.setItem(4, book);
        Material[] icons = {Material.LIME_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.YELLOW_CONCRETE, Material.PINK_CONCRETE};
        for (int i = 0; i < 4; i++) { int ans = order.get(i); ItemStack it = new ItemStack(icons[i]); ItemMeta m = it.getItemMeta(); m.displayName(Component.text(q.a()[ans], NamedTextColor.WHITE)); it.setItemMeta(m); inv.setItem(slots[i], it); map[slots[i]] = ans; }
        p.openInventory(inv);
    }

    @EventHandler public void drag(InventoryDragEvent e) { if (e.getView().getTopInventory().getHolder() instanceof QuizView) e.setCancelled(true); }

    @EventHandler public void click(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof QuizView v)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()) return;
        int ans = e.getSlot() < v.map.length ? v.map[e.getSlot()] : -1; if (ans < 0) return;
        int[] st = stage.get(p.getUniqueId()); if (st == null || st[0] != v.n) { p.closeInventory(); return; }
        p.closeInventory();
        if (ans == QUIZ[v.n].ok()) {
            st[0]++;
            if (st[0] >= QUIZ.length) { finish(p, false); return; }
            p.sendMessage(Component.text("[튜토리얼] 정답이에요! 계속 걸어가요. (" + st[0] + "/" + QUIZ.length + ")", NamedTextColor.GREEN)); p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);
        } else {
            p.sendMessage(Component.text("[튜토리얼] 아쉬워요. " + QUIZ[v.n].why() + " 이 부분을 다시 읽어 보세요.", NamedTextColor.RED)); p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.8f);
            p.teleportAsync(start(v.n));
        }
    }

    private void finish(Player p, boolean skipped) {
        stage.remove(p.getUniqueId()); since.remove(p.getUniqueId());
        if (done.add(p.getUniqueId())) try { Files.writeString(doneFile, p.getUniqueId() + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND); } catch (Exception ex) { getLogger().warning("done.txt: " + ex); }
        getLogger().info("TUTORIAL " + (skipped ? "skipped" : "passed") + " " + p.getName());
        p.teleportAsync(lobby()).thenRun(() -> p.getScheduler().run(this, t -> {
            p.setGameMode(GameMode.ADVENTURE == p.getGameMode() ? GameMode.SURVIVAL : p.getGameMode());
            p.showTitle(Title.title(Component.text("환영해요!", NamedTextColor.LIGHT_PURPLE), Component.text("즐거운 시간 보내세요")));
            p.sendMessage(Component.text("[루미나] 튜토리얼을 마쳤어요. 서버 메뉴는 /menu, 처음 온 친구는 48시간 동안 공격받지 않아요.", NamedTextColor.GOLD));
        }, null));
    }

    private void releaseTick() { long now = System.currentTimeMillis(); for (var en : new ArrayList<>(since.entrySet())) if (now - en.getValue() > 25 * 60_000L) { Player p = Bukkit.getPlayer(en.getKey()); if (p != null) { p.sendMessage(Component.text("[튜토리얼] 시간이 오래 지나 로비로 보내 드려요. 다시 보려면 /tutorial", NamedTextColor.GRAY)); p.getScheduler().run(this, t -> finish(p, true), null); } else { stage.remove(en.getKey()); since.remove(en.getKey()); } } }

    @Override public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (a.length == 4 && a[0].equals("dbg") && !(s instanceof Player pp && !pp.isOp())) {   // operator/console block probe
            int bx = Integer.parseInt(a[1]), by = Integer.parseInt(a[2]), bz = Integer.parseInt(a[3]);
            Bukkit.getRegionScheduler().execute(this, w, bx >> 4, bz >> 4, () -> getLogger().info("DBG " + bx + "," + by + "," + bz + " = " + w.getBlockAt(bx, by, bz).getType()));
            return true;
        }
        if (a.length == 1 && a[0].equals("falltest") && !(s instanceof Player)) {   // console: how fast does Slow Falling bring a mob down the intro height
            if (!logoReady) { getLogger().info("FALLTEST logo not ready"); return true; }
            Location top = new Location(w, lx + 0.5, ly + 1 + lh, lz + 0.5);
            Bukkit.getRegionScheduler().execute(this, top, () -> { var pig = w.spawn(top, org.bukkit.entity.Pig.class, e -> e.addScoreboardTag("lumina-managed-npc"));
                pig.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SLOW_FALLING, 600, 0)); long t0 = System.currentTimeMillis();
                pig.getScheduler().runAtFixedRate(this, task -> { double y = pig.getLocation().getY(); long ms = System.currentTimeMillis() - t0; getLogger().info("FALLTEST t=" + ms / 1000.0 + "s y=" + Math.round(y * 10) / 10.0 + " ground=" + pig.isOnGround() + " below=" + w.getBlockAt(pig.getLocation().add(0, -1, 0)).getType()); if (pig.isOnGround() || ms > 30000) { getLogger().info("FALLTEST done"); task.cancel(); pig.remove(); } }, null, 20, 20); });
            return true;
        }
        if (!(s instanceof Player p)) { s.sendMessage("게임 안에서만"); return true; }
        String sub = a.length == 0 ? "" : a[0];
        if (sub.equals("skip") || sub.equals("건너뛰기")) { if (in(p) && (p.isOp() || done.contains(p.getUniqueId()))) finish(p, true); else if (in(p)) p.sendMessage(Component.text("처음에는 끝까지 읽고 문제를 풀어 주세요. 막히면 /tutorial restart", NamedTextColor.GRAY)); else p.sendMessage(Component.text("튜토리얼 중이 아니에요.", NamedTextColor.GRAY)); return true; }
        if (sub.equals("restart") || sub.equals("다시")) { begin(p); return true; }
        if (sub.equals("intro") && p.isOp()) { if (!introOn || !logoReady) p.sendMessage(Component.text("첫 접속 연출이 꺼져 있어요 (로그 확인)", NamedTextColor.GRAY)); else if (!intro.containsKey(p.getUniqueId()) && !in(p)) intro(p, false); return true; }
        if (!in(p)) begin(p); else p.sendMessage(Component.text("이미 튜토리얼 중이에요. 앞으로 걸어가세요.", NamedTextColor.GRAY));
        return true;
    }
}
