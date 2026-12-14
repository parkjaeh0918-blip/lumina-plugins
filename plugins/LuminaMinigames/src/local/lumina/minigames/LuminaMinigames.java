package local.lumina.minigames;

import java.io.*;import java.nio.file.*;import java.time.*;import java.util.*;import java.util.concurrent.*;
import java.util.Comparator;
import org.bukkit.*;import org.bukkit.block.*;import org.bukkit.block.data.BlockData;import org.bukkit.command.*;import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;import org.bukkit.event.*;import org.bukkit.event.block.*;import org.bukkit.event.entity.*;import org.bukkit.event.inventory.*;import org.bukkit.event.player.*;
import org.bukkit.inventory.*;import org.bukkit.inventory.meta.ItemMeta;import org.bukkit.persistence.PersistentDataType;import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.*;import org.bukkit.util.Vector;
import net.kyori.adventure.text.Component;
import static local.lumina.minigames.GameRules.*;

/** Paper-only dedicated backend. Survival files, inventories, worlds and money are never accessed. */
public final class LuminaMinigames extends JavaPlugin implements Listener {
    /** Proxy plugin-message channel used to ask the proxy to move a player ("hub", "wildreturn" or a server name). Set it to match your proxy plugin. */
    static final String ROUTE_CHANNEL = "myserver:route";
 final EnumMap<Game,Arena> arenas=new EnumMap<>(Game.class);final Map<UUID,Game> playing=new HashMap<>();
 final Set<UUID> builders=new HashSet<>();final Map<UUID,Location> first=new HashMap<>(),second=new HashMap<>();
 final Map<UUID,Long> inputTimes=new HashMap<>(),throwsAt=new HashMap<>(),directHits=new HashMap<>();final MiniStore store=new MiniStore();final Random random=new java.security.SecureRandom();
 World world;Location lobby;NamespacedKey tag;boolean closed,setupBusy;int tick;
 /** 1.0.7: walk-on pads back to the hub (lobby square / casino) and the shared intent folder. */
 record Pad(String name,int x1,int y,int z1,int x2,int z2,String route,String intent,String label){boolean in(Location l){return l.getBlockX()>=x1&&l.getBlockX()<=x2&&l.getBlockZ()>=z1&&l.getBlockZ()<=z2&&l.getBlockY()>=y&&l.getBlockY()<=y+2;}}
 final List<Pad> pads=new ArrayList<>();final Map<UUID,String> onPad=new HashMap<>();final Map<UUID,Long> padAt=new HashMap<>();Path intents;
 static final class Menu implements InventoryHolder {Inventory inv;final Map<Integer,Game> games=new HashMap<>();boolean used,exit,server;public Inventory getInventory(){return inv;}}
 @Override public void onEnable(){
  try{Class.forName("io.papermc.paper.threadedregions.RegionizedServer");getLogger().severe("Install only in the separate Paper minigame backend, never in Folia survival/hub.");getServer().getPluginManager().disablePlugin(this);return;}catch(ClassNotFoundException expected){}
  try{
   saveDefaultConfig();tag=new NamespacedKey(this,"game-object");world=Bukkit.getWorld(getConfig().getString("dedicated-world","minigames"));
   if(world==null)throw new IllegalStateException("World in dedicated-world not found: "+getConfig().getString("dedicated-world","minigames")+"; no fallback to another world");
   lobby=getConfig().getLocation("world-lobby");if(lobby!=null&&lobby.getWorld()!=world)throw new IllegalStateException("Lobby is in another world");
   loadArenas();loadPads();refreshArrivalPoints();world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS,false);world.setGameRule(org.bukkit.GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER,0);world.getWorldBorder().setCenter(0,0);world.getWorldBorder().setSize(4096);
   world.setTime(0);world.setGameRule(org.bukkit.GameRules.ADVANCE_TIME,false);world.setGameRule(org.bukkit.GameRules.ADVANCE_WEATHER,false);world.setStorm(false);world.setThundering(false);
   world.setGameRule(org.bukkit.GameRules.SPAWN_PATROLS,false);world.setGameRule(org.bukkit.GameRules.SPAWN_PHANTOMS,false);world.setGameRule(org.bukkit.GameRules.SPAWN_WANDERING_TRADERS,false);world.setGameRule(org.bukkit.GameRules.SPAWN_WARDENS,false);world.setGameRule(org.bukkit.GameRules.SPAWNER_BLOCKS_WORK,false);
   int removed=0;for(LivingEntity entity:world.getLivingEntities())if(blockedMob(entity)){entity.remove();removed++;}getLogger().info("MINIGAMES_WORLD_POLICY morning fixed; creature spawning blocked; existing mobs removed="+removed);
   getServer().getPluginManager().registerEvents(this,this);getServer().getMessenger().registerOutgoingPluginChannel(this,ROUTE_CHANNEL);
   Bukkit.getScheduler().runTaskTimer(this,this::tick,5,5);getLogger().info("MINIGAMES_READY dedicated world; four arenas disabled until operator configuration; no economy rewards");
  }catch(Exception e){getLogger().log(java.util.logging.Level.SEVERE,"Minigames disabled safely; no survival data touched",e);getServer().getPluginManager().disablePlugin(this);}
 }
 @Override public void onDisable(){closed=true;for(Arena a:arenas.values()){for(Entity e:a.entities)if(e.isValid())e.remove();for(Arena.Member m:a.members.values()){Player p=Bukkit.getPlayer(m.id);if(p!=null){reveal(p);p.getInventory().clear();}}}store.close();}
 private Path file(String s){return getDataFolder().toPath().resolve(s);}
 private void later(Runnable r){if(!closed&&isEnabled())Bukkit.getScheduler().runTask(this,r);}
 private void loadArenas()throws Exception{
  YamlConfiguration saved=new YamlConfiguration();if(Files.exists(file("arenas.yml")))saved.load(file("arenas.yml").toFile());
  for(Game g:Game.values()){
   Arena a=new Arena(g,world);arenas.put(g,a);String root=g.name().toLowerCase(Locale.ROOT);try{a.enabled=saved.getBoolean(root+".enabled");a.min=Math.max(1,Math.min(12,saved.getInt(root+".min",2)));
   var regions=saved.getConfigurationSection(root+".regions");if(regions!=null)for(String s:regions.getKeys(false)){Box b=Arena.box(regions.getConfigurationSection(s));if(b.volume()>262144||b.y1()<world.getMinHeight()||b.y2()>=world.getMaxHeight())throw new IllegalStateException("Oversized arena region");a.regions.put(s,b);}
   var points=saved.getConfigurationSection(root+".points");if(points!=null)for(String s:points.getKeys(false)){Location l=points.getLocation(s);if(l==null||l.getWorld()!=world)throw new IllegalStateException("Unknown point world");a.points.put(s,l);}
   Path template=file("templates/"+root+".yml");if(Files.exists(template)){
    YamlConfiguration y=new YamlConfiguration();y.load(template.toFile());Box floor=a.regions.get("floor");if(!world.getUID().toString().equals(y.getString("world"))||floor==null||floor.volume()>4096)throw new IllegalStateException("Template world/region mismatch");
    var blocks=y.getConfigurationSection("blocks");if(blocks==null||blocks.getKeys(false).size()!=floor.volume())throw new IllegalStateException("Template incomplete");
    for(String key:blocks.getKeys(false)){int[] p=xyz(key);if(!floor.contains(p[0],p[1],p[2]))throw new IllegalStateException("Template outside floor");String data=blocks.getString(key);BlockData block=Bukkit.createBlockData(data);if(!block.getMaterial().isBlock()||block.getMaterial().isAir()||block.getMaterial()==Material.TNT)throw new IllegalStateException("Invalid floor");a.template.put(key,data);}
   }
   Path marker=file("rounds/"+root+".yml");if(Files.exists(marker)){YamlConfiguration y=new YamlConfiguration();y.load(marker.toFile());if(y.getInt("format")!=1)throw new IllegalStateException("Unknown match checkpoint");a.dirty=y.getBoolean("dirty");}
   if(a.dirty){if(a.template.isEmpty()&&(a.game==Game.SAND||a.game==Game.ANVIL)){a.phase=Phase.ERROR;getLogger().severe("Recovery requires original floor: "+root);}else reset(a,"서버 재시작 복구",false);} // 1.1.0: hide/race have no floor to restore; a restart mid-round used to lock them
   else if(a.enabled&&!a.missing(lobby).isEmpty()){a.enabled=false;getLogger().warning("Arena disabled due to incomplete configuration: "+root);}
   }catch(Exception e){a.phase=Phase.ERROR;a.enabled=false;a.dirty=true;a.template.clear();getLogger().log(java.util.logging.Level.SEVERE,"Arena data rejected and preserved: "+root,e);}
  }
  // Cleanup is restricted to entities carrying this plugin's exact tag in the dedicated world.
  for(Entity e:world.getEntities())if(e.getPersistentDataContainer().has(tag,PersistentDataType.STRING))e.remove();
 }
 private String arenaText(){YamlConfiguration y=new YamlConfiguration();for(Arena a:arenas.values()){String r=a.key();y.set(r+".enabled",a.enabled);y.set(r+".min",a.min);a.regions.forEach((n,b)->Arena.saveBox(y.createSection(r+".regions."+n),b));a.points.forEach((n,l)->y.set(r+".points."+n,l));}return y.saveToString();}
 private void saveArenas(CommandSender p){setupBusy=true;store.write(file("arenas.yml"),arenaText()).whenComplete((v,e)->later(()->{setupBusy=false;if(e!=null){for(Arena a:arenas.values())a.enabled=false;p.sendMessage("§c설정 저장 실패. 참가를 차단했습니다.");getLogger().log(java.util.logging.Level.SEVERE,"Arena save failed",e);}else p.sendMessage("§a설정 저장 완료");}));}
 private CompletableFuture<Void> checkpoint(Arena a,boolean dirty){YamlConfiguration y=new YamlConfiguration();y.set("format",1);y.set("dirty",dirty);y.set("round",a.round==null?null:a.round.toString());y.set("world",world.getUID().toString());return store.write(file("rounds/"+a.key()+".yml"),y.saveToString());}
 private static int[] xyz(String key){String[] v=key.split("_");if(v.length!=3)throw new IllegalArgumentException("Invalid coordinate");return new int[]{Integer.parseInt(v[0]),Integer.parseInt(v[1]),Integer.parseInt(v[2])};}
 private boolean admin(Player p){return p.hasPermission("lumina.minigame.admin");}
 private boolean design(Player p){return admin(p)&&builders.contains(p.getUniqueId());}
 private boolean safe(Location l){return l!=null&&l.getWorld()==world&&l.getY()>=world.getMinHeight()+1&&l.getY()<world.getMaxHeight()-2&&l.getBlock().isPassable()&&l.clone().add(0,1,0).getBlock().isPassable()&&l.clone().subtract(0,.2,0).getBlock().getType().isSolid();}
 private void clean(Player p){p.closeInventory();p.getInventory().clear();p.setFlying(false);p.setAllowFlight(false);p.setGameMode(GameMode.ADVENTURE);p.setCollidable(false);p.setFireTicks(0);p.setFallDistance(0);p.setFoodLevel(20);p.setHealth(Math.min(20,p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue()));for(var effect:p.getActivePotionEffects())p.removePotionEffect(effect.getType());}
 private final Set<UUID> cityEntries=new HashSet<>();
 private void prepareMenu(Player p){clean(p);p.getInventory().setItem(0,item(Material.COMPASS,"§b서버 메뉴 · 로비/야생으로 이동"));}
 private void home(Player p){
  prepareMenu(p);
  if(cityEntries.contains(p.getUniqueId())){requestHub(p);return;}
  spawnLobby(p);
 }
 private void spawnLobby(Player p){if(safe(lobby)){p.teleport(lobby);}else{Location fallback=world.getSpawnLocation();if(safe(fallback))p.teleport(fallback);p.setInvulnerable(true);p.sendMessage("§e로비 설정 중입니다. /menu 또는 /mg return 으로 돌아갈 수 있습니다.");}}
 private void reveal(Player p){for(Player viewer:Bukkit.getOnlinePlayers())viewer.showPlayer(this,p);}
 private ItemStack item(Material mat,String name){ItemStack i=new ItemStack(mat);ItemMeta m=i.getItemMeta();m.setDisplayName(name);m.setUnbreakable(true);m.getPersistentDataContainer().set(tag,PersistentDataType.STRING,"kit");i.setItemMeta(m);return i;}
 private void kit(Player p,Arena a){clean(p);p.setInvulnerable(false);p.setGameMode(GameMode.SURVIVAL);if(a.game==Game.SAND)p.setCollidable(true);/* CraftBukkit: non-collidable players are not pickable, so snowballs would pass through */if(a.game!=Game.SAND)p.getInventory().setItem(8,item(Material.COMPASS,"§b경기 나가기 메뉴"));if(a.game==Game.SAND){ItemStack spade=item(Material.DIAMOND_SHOVEL,"§e모래 전용 삽");spade.addUnsafeEnchantment(org.bukkit.enchantments.Enchantment.EFFICIENCY,5);p.getInventory().setItem(0,spade);refill(p);}if(a.game==Game.HIDE&&p.getUniqueId().equals(a.seeker))p.getInventory().setItem(0,item(Material.STICK,"§c술래 탐지 막대"));}
 private void refill(Player p){ItemStack snow=item(Material.SNOWBALL,"§f무한 눈덩이");snow.setAmount(16);p.getInventory().setItem(1,snow);}
 private boolean kit(ItemStack i){return i!=null&&i.hasItemMeta()&&i.getItemMeta().getPersistentDataContainer().has(tag,PersistentDataType.STRING);}
 private boolean pocket(Player p){try{Class<?> c=Class.forName("org.geysermc.floodgate.api.FloodgateApi");Object api=c.getMethod("getInstance").invoke(null);Object user=c.getMethod("getPlayer",UUID.class).invoke(api,p.getUniqueId());return user!=null&&user.getClass().getMethod("getUiProfile").invoke(user).toString().equals("POCKET");}catch(ReflectiveOperationException|LinkageError e){return false;}}
 private void menu(Player p){if(playing.containsKey(p.getUniqueId())){Menu exit=new Menu();exit.exit=true;exit.inv=Bukkit.createInventory(exit,36,"루미나 · 경기 나가기");exit.inv.setItem(13,item(Material.PAPER,"§e나가면 현재 경기에서 탈락합니다"));exit.inv.setItem(31,item(Material.OAK_DOOR,"§c참가 취소 · 나가기"));exit.inv.setItem(35,item(Material.BARRIER,"§f계속 플레이"));p.openInventory(exit.inv);return;}Menu m=new Menu();m.inv=Bukkit.createInventory(m,36,"루미나 · 미니게임");int[] slots=pocket(p)?new int[]{7,10,19,22}:new int[]{10,12,14,16};Material[] icons={Material.DIAMOND_SHOVEL,Material.FEATHER,Material.BOOKSHELF,Material.ANVIL};int n=0;for(Game g:Game.values()){Arena a=arenas.get(g);ItemStack i=item(icons[n],"§b"+g.label);var meta=i.getItemMeta();meta.setLore(List.of(a.enabled?"§a클릭하여 참가 구역으로":"§7경기장 설정 중","§7대기 "+a.queue.size()+"명 · "+a.phase,"§7참가 구역을 벗어나면 대기 취소"));i.setItemMeta(meta);m.inv.setItem(slots[n],i);m.games.put(slots[n++],g);}m.inv.setItem(30,item(Material.ARROW,"§f야생 서버로 돌아가기"));m.inv.setItem(32,item(Material.BEACON,"§b도시 광장으로"));m.inv.setItem(35,item(Material.BARRIER,"§c닫기"));p.openInventory(m.inv);}
 private void serverMenu(Player p){Menu m=new Menu();m.server=true;m.inv=Bukkit.createInventory(m,27,"루미나 · 서버 메뉴");m.inv.setItem(11,item(Material.BEACON,"§b도시 광장으로"));m.inv.setItem(15,item(Material.OAK_DOOR,"§a야생 서버로 돌아가기"));p.openInventory(m.inv);}
 private void route(Player p){leave(p,false);try{ByteArrayOutputStream b=new ByteArrayOutputStream();new DataOutputStream(b).writeUTF("wildreturn");p.sendPluginMessage(this,ROUTE_CHANNEL,b.toByteArray());p.sendMessage("§a야생 서버로 복귀 요청 중…");}catch(IOException e){p.sendMessage("§c야생 이동 요청 실패");}}
 // 1.0.9: explicit way back to the hub Game Center (the old single button said "survival" but sent lobby visitors to the hub).
 private void hubRoute(Player p){leave(p,false);requestHub(p);}
 // 1.1.4: every way back to the hub lands on the city plaza (the hub plugin reads <uuid>.plaza), never the old lobby
 private void plazaMarker(Player p){if(intents==null)return;try{Files.createDirectories(intents);Path tmp=Files.createTempFile(intents,"plaza-",".tmp");try{Files.writeString(tmp,Long.toString(System.currentTimeMillis()));Files.move(tmp,intents.resolve(p.getUniqueId()+".plaza"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}finally{Files.deleteIfExists(tmp);}}catch(IOException|RuntimeException ex){getLogger().warning("PLAZA_MARKER_FAILED "+ex.getMessage());}}
 private void requestHub(Player p){plazaMarker(p);try{ByteArrayOutputStream b=new ByteArrayOutputStream();new DataOutputStream(b).writeUTF("hub");p.sendPluginMessage(this,ROUTE_CHANNEL,b.toByteArray());p.sendMessage("§b도시 광장으로 이동 요청 중…");}catch(IOException e){p.sendMessage("§c이동 요청 실패");}}
 private boolean blockedMob(Entity e){return e instanceof LivingEntity&&!(e instanceof Player)&&!(e instanceof ArmorStand);}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void creature(CreatureSpawnEvent e){if(e.getLocation().getWorld()==world&&blockedMob(e.getEntity()))e.setCancelled(true);}
 @EventHandler(priority=EventPriority.HIGHEST) public void serverShortcut(PlayerSwapHandItemsEvent e){if(e.getPlayer().getWorld()==world&&e.getPlayer().isSneaking()){e.setCancelled(true);serverMenu(e.getPlayer());}}
 @Override public boolean onCommand(CommandSender s,Command c,String label,String[] args){
  if(!(s instanceof Player p)){s.sendMessage("게임 내 /mg 사용. 상태: "+arenas.values().stream().map(a->a.key()+":"+a.phase).toList());return true;}
  if(c.getName().equalsIgnoreCase("miniservermenu")){serverMenu(p);return true;}
  try{
   if(args.length==0){menu(p);return true;}String action=args[0].toLowerCase(Locale.ROOT);
   if(action.equals("return")){route(p);return true;}if(action.equals("leave")){leave(p,true);return true;}if(action.equals("join")&&args.length==2){join(p,arenas.get(Game.parse(args[1])));return true;}
   if(action.equals("lobby")&&args.length==1){leave(p,true);return true;}
   if(!admin(p)){p.sendMessage("§c운영자 전용 설정 명령입니다.");return true;}
   if(p.getWorld()!=world){p.sendMessage("§c미니게임 전용 월드에서 설정하세요.");return true;}
   if(action.equals("build")){if(playing.containsKey(p.getUniqueId()))throw new IllegalStateException("경기에서 먼저 나가세요");if(builders.remove(p.getUniqueId())){p.setInvulnerable(false);home(p);p.sendMessage("§a건축 모드 해제");}else{builders.add(p.getUniqueId());p.setGameMode(GameMode.CREATIVE);p.setInvulnerable(true);p.sendMessage("§a건축 모드 · 야생과 인벤토리 별도");}return true;}
   if(action.equals("pos1")||action.equals("pos2")){Location at=p.getLocation().clone();if(args.length==2&&args[1].equals("target")){Block b=p.getTargetBlockExact(8);if(b==null)throw new IllegalArgumentException("8블록 안의 모서리 블록을 바라보세요");at=b.getLocation();}else if(args.length==4)at=new Location(world,Integer.parseInt(args[1]),Integer.parseInt(args[2]),Integer.parseInt(args[3]));else if(args.length!=1)throw new IllegalArgumentException("pos1/pos2 [target 또는 x y z]");if(at.getY()<world.getMinHeight()||at.getY()>=world.getMaxHeight()||Math.abs(at.getX())>2048||Math.abs(at.getZ())>2048)throw new IllegalArgumentException("설정 범위는 ±2048 내부");(action.equals("pos1")?first:second).put(p.getUniqueId(),at);p.sendMessage("§a"+action+" 선택: "+at.getBlockX()+","+at.getBlockY()+","+at.getBlockZ());return true;}
   if(action.equals("status")){for(Arena a:arenas.values())p.sendMessage("§b"+a.key()+" · "+a.phase+" · "+(a.enabled?"열림":"닫힘")+" · 누락: "+a.missing(lobby));return true;}
   if(setupBusy)throw new IllegalStateException("설정 저장 중입니다");
   if(action.equals("lobby")&&args.length==2&&args[1].equals("set")){if(!safe(p.getLocation()))throw new IllegalArgumentException("안전한 바닥 위에서 설정하세요");lobby=p.getLocation().clone();getConfig().set("world-lobby",lobby);setupBusy=true;store.write(file("config.yml"),getConfig().saveToString()).whenComplete((v,e)->later(()->{setupBusy=false;p.sendMessage(e==null?"§a공용 로비 저장":"§c로비 저장 실패");}));return true;}
   if(args.length<2){help(p);return true;}Arena a=arenas.get(Game.parse(args[1]));
   if(action.equals("stop")||action.equals("disable")){a.enabled=false;reset(a,"운영자 중지",false);saveArenas(p);return true;}
   if(a.phase!=Phase.WAITING||!a.queue.isEmpty())throw new IllegalStateException("disable 후 대기 상태에서 설정하세요");
   if(action.equals("room")&&args.length==2){setRoom(p,a);return true;}
   if(action.equals("point")&&args.length==3){String name=args[2];if(!Set.of("wait","spawn","spectator","seeker").contains(name))throw new IllegalArgumentException("wait/spawn/spectator/seeker");if(!safe(p.getLocation()))throw new IllegalArgumentException("안전한 바닥이 필요합니다");a.points.put(name,p.getLocation().clone());a.enabled=false;saveArenas(p);return true;}
   if(action.equals("region")&&args.length==3){String name=args[2];if(!name.matches("arena|queue|floor|finish|cp[1-9][0-9]?"))throw new IllegalArgumentException("arena/queue/floor/finish/cp1...");Location x=first.get(p.getUniqueId()),y=second.get(p.getUniqueId());if(x==null||y==null||x.getWorld()!=world||y.getWorld()!=world)throw new IllegalArgumentException("먼저 /mg pos1, /mg pos2 선택");Box b=Box.between(x.getBlockX(),x.getBlockY(),x.getBlockZ(),y.getBlockX(),y.getBlockY(),y.getBlockZ());if(b.volume()>262144||b.x2()-b.x1()>63||b.z2()-b.z1()>63)throw new IllegalArgumentException("최대 64×64 / 262144칸");if(name.equals("floor")){if(b.y1()!=b.y2()||b.volume()>4096)throw new IllegalArgumentException("floor는 한 층·4096칸 이하");if(!a.template.isEmpty())throw new IllegalArgumentException("이미 저장한 바닥 범위는 덮어쓰지 않습니다. 별도 이관 필요");}a.regions.put(name,b);a.enabled=false;saveArenas(p);return true;}
   if(action.equals("save")&&args.length==3&&args[2].equals("confirm")){capture(p,a);return true;}
   if(action.equals("enable")){List<String> missing=a.missing(lobby);if(!missing.isEmpty())throw new IllegalArgumentException("설정 필요: "+missing);validate(a);a.enabled=true;saveArenas(p);return true;}
   if(action.equals("minimum")&&args.length==3){int minimum=Integer.parseInt(args[2]);if(minimum<1||minimum>12)throw new IllegalArgumentException("최소 인원 1~12");a.min=minimum;saveArenas(p);return true;}
   help(p);
  }catch(Exception e){p.sendMessage("§c"+e.getMessage());}return true;
 }
 private void help(Player p){p.sendMessage("§e/mg build | lobby set | room <sand/race/hide/anvil> (현재 위치 중심 5×5 참가 방) | pos1 | pos2 | region <종목> <arena/queue/floor/finish/cp1> | point <종목> <wait/spawn/spectator/seeker> | save <종목> confirm | enable <종목> | disable <종목> | minimum <종목> <1~12> | status");}
 private void setRoom(Player p,Arena a){
  if(a.enabled)throw new IllegalArgumentException("먼저 /mg disable "+a.key()+" 로 참가를 닫으세요");
  Location at=p.getLocation().clone();if(!safe(at))throw new IllegalArgumentException("참가 방 중앙의 안전한 바닥 위에 서세요");
  Box box=GameRules.waitingRoom(at.getBlockX(),at.getBlockY(),at.getBlockZ(),world.getMinHeight(),world.getMaxHeight());
  if(lobby!=null&&box.contains(lobby.getX(),lobby.getY(),lobby.getZ()))throw new IllegalArgumentException("로비 입장 지점과 참가 방을 분리하세요");
  for(Arena other:arenas.values())for(String region:List.of("arena","queue")){
   if(other==a&&region.equals("queue"))continue;Box b=other.regions.get(region);
   if(b!=null&&b.overlaps(box))throw new IllegalArgumentException("다른 경기장/참가 방과 겹칩니다: "+other.key()+" "+region);
  }
  // Only register a trigger. Do not build blocks or replace the operator's room design.
  Box oldBox=a.regions.put("queue",box);Location oldWait=a.points.put("wait",at);setupBusy=true;
  store.write(file("arenas.yml"),arenaText()).whenComplete((v,e)->later(()->{
   setupBusy=false;if(e!=null){if(oldBox==null)a.regions.remove("queue");else a.regions.put("queue",oldBox);if(oldWait==null)a.points.remove("wait");else a.points.put("wait",oldWait);p.sendMessage("§c참가 방 저장 실패 · 이전 설정을 유지합니다");return;}
   p.sendMessage("§a"+a.game.label+" 참가 방 저장: 중심 기준 5×5, 높이 3블록 · 들어가면 대기/나오면 취소");
   p.sendMessage("§7경기장 설정을 끝낸 뒤 /mg enable "+a.key()+" 로 여세요");
  }));
 }
 private void validate(Arena a){
  if(a.in("arena",lobby)||a.in("queue",lobby))throw new IllegalArgumentException("공용 로비는 경기장/참가 구역 밖에 배치하세요");
  for(Arena other:arenas.values())if(other!=a){Location viewing=a.points.get("spectator"),theirViewing=other.points.get("spectator");if(viewing!=null&&other.in("arena",viewing)||theirViewing!=null&&a.in("arena",theirViewing))throw new IllegalArgumentException("관전석이 다른 경기장 안에 있습니다");}
  for(Location l:a.points.values())if(!safe(l))throw new IllegalArgumentException("위치에 안전한 바닥/머리 공간이 없습니다");
  for(Arena other:arenas.values())if(other!=a)for(String x:List.of("arena","queue"))for(String y:List.of("arena","queue")){Box b=a.regions.get(x),d=other.regions.get(y);if(b!=null&&d!=null&&b.overlaps(d))throw new IllegalArgumentException("다른 경기장/대기 구역과 겹칩니다: "+other.key());}
  Box area=a.regions.get("arena");if(area.volume()>262144)throw new IllegalArgumentException("경기장 과대");
  for(int cp=1;cp<=99;cp++)if(a.regions.containsKey("cp"+cp)){if(a.game!=Game.RACE||!area.encloses(a.regions.get("cp"+cp))||(cp>1&&!a.regions.containsKey("cp"+(cp-1))))throw new IllegalArgumentException("체크포인트는 경기장 안에 cp1부터 연속 번호");}
  if(a.game==Game.RACE&&!area.encloses(a.regions.get("finish")))throw new IllegalArgumentException("결승점은 경기장 안");
  if(a.game==Game.HIDE&&!a.in("arena",a.points.get("seeker")))throw new IllegalArgumentException("술래 출발점은 경기장 안");
  if(a.game==Game.ANVIL){Box f=a.regions.get("floor");if(area.y2()-f.y1()<9)throw new IllegalArgumentException("모루 위 공간 높이 9블록 이상");for(int x=f.x1();x<=f.x2();x++)for(int z=f.z1();z<=f.z2();z++)for(int y=f.y1()+1;y<=area.y2();y++)if(!world.getBlockAt(x,y,z).isPassable())throw new IllegalArgumentException("모루 낙하 경로를 비워 주세요");}
 }
 private void capture(Player p,Arena a){
  if(a.game!=Game.SAND&&a.game!=Game.ANVIL)throw new IllegalArgumentException("바닥 복구 저장은 sand/anvil 전용");Box f=a.regions.get("floor");if(f==null||f.volume()>4096||f.y1()!=f.y2())throw new IllegalArgumentException("floor부터 지정하세요");
  YamlConfiguration y=new YamlConfiguration();y.set("world",world.getUID().toString());Map<String,String> data=new LinkedHashMap<>();
  for(int x=f.x1();x<=f.x2();x++)for(int z=f.z1();z<=f.z2();z++){Block b=world.getBlockAt(x,f.y1(),z);if(b.getState() instanceof TileState||!b.getType().isSolid()||b.getType()==Material.TNT||(a.game==Game.SAND&&b.getType()!=Material.SAND))throw new IllegalArgumentException("허용되지 않은 바닥: "+b.getType());String key=x+"_"+f.y1()+"_"+z;data.put(key,b.getBlockData().getAsString());y.set("blocks."+key,data.get(key));}
  setupBusy=true;Path out=file("templates/"+a.key()+".yml");CompletableFuture<Void> previous=Files.exists(out)?store.write(file("template-history/"+a.key()+"-"+System.currentTimeMillis()+".yml"),read(out)):CompletableFuture.completedFuture(null);
  previous.thenCompose(v->store.write(out,y.saveToString())).whenComplete((v,e)->later(()->{setupBusy=false;if(e!=null){a.enabled=false;p.sendMessage("§c원본 저장 실패 · 참가 차단");return;}a.template.clear();a.template.putAll(data);p.sendMessage("§a바닥 "+data.size()+"칸 원본 저장 완료. /mg enable "+a.key());}));
 }
 private String read(Path p){try{return Files.readString(p);}catch(IOException e){throw new IllegalStateException("기존 원본 백업 실패",e);}}
 private void join(Player p,Arena a){if(design(p)){p.sendMessage("§e/mg build 로 건축 모드를 먼저 해제하세요");return;}if(playing.containsKey(p.getUniqueId())){p.sendMessage("§e/mg leave 로 먼저 나가세요");return;}if(!a.enabled||!safe(a.points.get("wait"))||a.phase==Phase.ERROR||a.phase==Phase.RESETTING||a.phase==Phase.STARTING){p.sendMessage("§e경기장 설정/복구 중입니다");return;}if(a.phase!=Phase.WAITING&&a.phase!=Phase.COUNTDOWN){p.sendMessage("§e진행 중입니다. 다음 판을 기다려 주세요");return;}p.closeInventory();p.teleport(a.points.get("wait"));}
 private void leave(Player p,boolean home){Game g=playing.remove(p.getUniqueId());for(Arena a:arenas.values())a.queue.remove(p.getUniqueId());if(g!=null){Arena a=arenas.get(g);Arena.Member m=a.members.remove(p.getUniqueId());if(m!=null)undisguise(p,m);checkWin(a);}if(home)home(p);else{p.getInventory().clear();reveal(p);}}
 private void tick(){if(closed)return;tick+=5;if(tick%20==0)refreshArrivalPoints();long now=System.nanoTime();voidRescue();pads();for(Arena a:arenas.values()){if(a.game==Game.HIDE){if(tick%10==0)refreshDisguises(a);seekerView(a,now);}
  if(tick%20==0)a.entities.removeIf(e->!e.isValid());
  if(!a.enabled||a.phase==Phase.ERROR||a.phase==Phase.RESETTING||a.phase==Phase.STARTING)continue;
  if(a.phase==Phase.WAITING||a.phase==Phase.COUNTDOWN){queue(a,now);continue;}
  for(Player visitor:world.getPlayers())if(!design(visitor)&&!a.members.containsKey(visitor.getUniqueId())&&a.in("arena",visitor.getLocation()))visitor.teleport(a.points.get("spectator"));
  if(a.phase==Phase.PREVIEW&&now>=a.deadline){hideStart(a);continue;}if(a.phase==Phase.HIDING&&now>=a.deadline){seekStart(a);continue;}
  for(Arena.Member m:new ArrayList<>(a.members.values())){Player p=Bukkit.getPlayer(m.id);if(p==null)continue;if(!m.alive||m.finished){if(a.in("arena",p.getLocation()))p.teleport(a.points.get("spectator"));continue;}
   if(a.phase==Phase.PREVIEW){if(m.id.equals(a.seeker)&&!a.in("arena",p.getLocation()))p.teleport(a.points.get("seeker"));continue;}
   if(a.game==Game.HIDE&&m.id.equals(a.seeker)&&a.phase==Phase.HIDING){if(p.getLocation().distanceSquared(a.points.get("seeker"))>.1)p.teleport(a.points.get("seeker"));continue;}
   if(!a.in("arena",p.getLocation())||p.getLocation().getY()<a.regions.get("arena").y1()+.05||p.getLocation().getBlock().isLiquid()){
    if(a.game==Game.RACE){p.setFireTicks(0);p.setFallDistance(0);p.teleport(m.checkpointAt);}
    else eliminate(a,m,"경기장 이탈/탈락");continue;
   }
   if(a.game==Game.RACE&&a.phase==Phase.PLAYING){String next="cp"+(m.checkpoint+1);if(a.in(next,p.getLocation())&&safe(p.getLocation())){m.checkpoint++;m.checkpointAt=p.getLocation().clone();p.sendMessage("§a체크포인트 "+m.checkpoint);title(p,"","§a체크포인트 "+m.checkpoint+" 저장",1200);p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_BELL,.6f,1.6f);}
    int total=(int)a.regions.keySet().stream().filter(s->s.matches("cp[0-9]+")).count();if(a.in("finish",p.getLocation())&&GameRules.finishes(m.checkpoint,total)){m.finished=true;m.finish=now;p.sendMessage("§6완주!");title(p,"§6§l완주!","§f관전석에서 다른 선수를 기다려요",2200);p.teleport(a.points.get("spectator"));a.deadline=Math.min(a.deadline,now+30_000_000_000L);checkWin(a);}}
   if(m.blockAt!=null){if(p.getLocation().distanceSquared(m.anchor)>.0225)undisguise(p,m);}else if(m.crouchSince>0&&a.game==Game.HIDE&&!m.id.equals(a.seeker)){if(!p.isSneaking()||m.crouchAt==null||p.getLocation().distanceSquared(m.crouchAt)>.0225){m.crouchSince=0;}else{long held=(now-m.crouchSince)/1_000_000L;if(held>=3000){m.crouchSince=0;disguise(p,a,m);}else if(tick%5==0)p.sendActionBar(Component.text("§e변장 중… §f"+String.format("%.1f",(3000-held)/1000.0)+"초 그대로 웅크리고 있어요"));}}
   if(tick%20==0)p.sendActionBar(Component.text(a.game.label+" · "+Math.max(0,(a.deadline-now)/1_000_000_000L)+"초"));
  }
  if(tick%20==0)updateBar(a,now);if(a.phase==Phase.PLAYING&&a.game==Game.ANVIL)hazards(a,now);
  if((a.phase==Phase.PLAYING||a.phase==Phase.HIDING)&&now>=a.deadline){if(a.game==Game.HIDE&&a.phase==Phase.PLAYING)finish(a,a.members.values().stream().filter(m->m.alive&&!m.id.equals(a.seeker)).map(m->m.id).toList(),"숨는 팀 승리");else if(a.game==Game.RACE)finish(a,a.members.values().stream().filter(m->m.finished).sorted(Comparator.comparingLong(m->m.finish)).map(m->m.id).toList(),"완주 순위");else finish(a,List.of(),"시간 종료 · 무승부");}
 }}
 private void queue(Arena a,long now){a.queue.removeIf(id->{Player p=Bukkit.getPlayer(id);return p==null||!a.in("queue",p.getLocation())||playing.containsKey(id)||builders.contains(id);});
  for(Player p:world.getPlayers())if(a.queue.size()<Math.min(12,getConfig().getInt("max-players",12))&&!builders.contains(p.getUniqueId())&&!playing.containsKey(p.getUniqueId())&&a.in("queue",p.getLocation())){boolean elsewhere=arenas.values().stream().anyMatch(o->o!=a&&o.queue.contains(p.getUniqueId()));if(!elsewhere&&a.queue.add(p.getUniqueId()))p.sendMessage("§b"+a.game.label+" 참가 대기 · 구역 밖으로 나가면 취소");}
  if(a.queue.size()<a.min&&tick%20==0)for(UUID id:a.queue){Player p=Bukkit.getPlayer(id);if(p!=null)p.sendActionBar(Component.text("§b"+a.game.label+" §f대기 "+a.queue.size()+"/"+a.min+"명 · "+(a.min-a.queue.size())+"명 더 오면 시작 · 기둥 밖으로 나가면 취소"));}if(a.queue.size()<a.min){a.phase=Phase.WAITING;a.countdown=0;return;}if(a.phase==Phase.WAITING){a.phase=Phase.COUNTDOWN;a.countdown=now+Math.max(3,getConfig().getInt("countdown-seconds",20))*1_000_000_000L;}
  if(tick%20==0)for(UUID id:a.queue){Player p=Bukkit.getPlayer(id);if(p!=null)p.sendActionBar(Component.text(a.game.label+" 시작까지 "+Math.max(0,(a.countdown-now)/1_000_000_000L)+"초 · "+a.queue.size()+"명"));}
  if(tick%20==0){long left=(a.countdown-now)/1_000_000_000L;if(left>=1&&left<=5)for(UUID id:a.queue){Player p=Bukkit.getPlayer(id);if(p!=null){title(p,"§e§l"+left,"§f"+a.game.label+" 곧 시작",900);p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_HAT,.7f,1.2f);}}}if(now>=a.countdown)start(a);
 }
 private void start(Arena a){try{validate(a);}catch(Exception e){a.phase=Phase.ERROR;a.enabled=false;getLogger().warning("Start refused: "+a.key()+" "+e.getMessage());return;}
  a.phase=Phase.STARTING;a.round=UUID.randomUUID();a.dirty=true;for(UUID id:a.queue){Player p=Bukkit.getPlayer(id);if(p!=null){a.members.put(id,new Arena.Member(id));playing.put(id,a.game);}}a.queue.clear();
  checkpoint(a,true).whenComplete((v,e)->later(()->{if(e!=null){a.phase=Phase.ERROR;getLogger().severe("Round checkpoint failed; no game mutation allowed");return;}if(a.members.size()<a.min){reset(a,"참가자 부족",false);return;}
   if(a.game==Game.HIDE){List<UUID> ids=new ArrayList<>(a.members.keySet());a.seeker=ids.get(random.nextInt(ids.size()));a.phase=Phase.PREVIEW;a.deadline=System.nanoTime()+10_000_000_000L;for(Arena.Member m:a.members.values()){Player p=Bukkit.getPlayer(m.id);if(p==null)continue;kit(p,a);if(m.id.equals(a.seeker)){p.teleport(a.points.get("seeker"));p.setGameMode(GameMode.SPECTATOR);p.sendMessage("§e10초간 맵 구경. 이후 30초 숨는 시간이 있습니다");intro(p,a,true);}else{p.teleport(lobby);p.sendMessage("§e술래가 맵을 살피는 중입니다. 잠시 기다려 주세요");intro(p,a,false);}}}
   else{a.phase=Phase.PLAYING;a.deadline=System.nanoTime()+Math.max(30,getConfig().getInt("round-seconds",300))*1_000_000_000L;int slot=0,count=a.members.size();for(Arena.Member m:a.members.values()){Player p=Bukkit.getPlayer(m.id);if(p!=null){kit(p,a);Location at=scatter(a,slot++,count);p.teleport(at);m.checkpointAt=at.clone();p.sendMessage("§a"+a.game.label+" 시작!");intro(p,a,false);}}}
  }));
 }
 // 1.0.4: on-screen guidance only (titles, one-line rules, boss bar timer, celebration). Game rules and money untouched.
 private final Map<Game,net.kyori.adventure.bossbar.BossBar> bars=new EnumMap<>(Game.class);
 private static String rule(Game g,boolean seeker){return switch(g){case SAND->"삽으로 모래를 부숴 상대를 용암에 빠뜨리세요 · 눈덩이로 밀기";case RACE->"체크포인트를 지나 결승 아치까지 · 떨어지면 마지막 체크포인트로";case HIDE->seeker?"막대기로 수상한 블록과 사람을 때려 찾아내세요":"허용 블록 위에서 웅크리면 그 블록으로 변장해요";case ANVIL->"빨갛게 변한 칸을 피하세요 · 떨어지는 모루에 맞으면 탈락";};}
 private void title(Player p,String t,String sub,int stay){p.showTitle(net.kyori.adventure.title.Title.title(Component.text(t),Component.text(sub),net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(150),java.time.Duration.ofMillis(stay),java.time.Duration.ofMillis(300))));}
 private void intro(Player p,Arena a,boolean seeker){title(p,"§b§l"+a.game.label,"§f"+rule(a.game,seeker),2600);p.sendMessage("§b["+a.game.label+"] §f"+rule(a.game,seeker));p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_PLING,.7f,1.4f);}
 private void updateBar(Arena a,long now){if(a.phase!=Phase.PLAYING&&a.phase!=Phase.HIDING&&a.phase!=Phase.PREVIEW){hideBar(a);return;}long left=Math.max(0,(a.deadline-now)/1_000_000_000L);long total=a.phase==Phase.PLAYING?Math.max(30,getConfig().getInt("round-seconds",300)):a.phase==Phase.HIDING?30:10;String state=a.phase==Phase.PREVIEW?"술래 준비":a.phase==Phase.HIDING?"숨는 시간":a.game==Game.RACE?"완주 "+a.members.values().stream().filter(m->m.finished).count()+"명":"생존 "+a.alive()+"명";net.kyori.adventure.bossbar.BossBar bar=bars.computeIfAbsent(a.game,g->net.kyori.adventure.bossbar.BossBar.bossBar(Component.empty(),1f,net.kyori.adventure.bossbar.BossBar.Color.BLUE,net.kyori.adventure.bossbar.BossBar.Overlay.PROGRESS));bar.name(Component.text("§f"+a.game.label+" · "+state+" · 남은 시간 "+left/60+":"+String.format("%02d",left%60)));bar.progress(Math.max(0f,Math.min(1f,(float)left/total)));bar.color(left<=10?net.kyori.adventure.bossbar.BossBar.Color.RED:net.kyori.adventure.bossbar.BossBar.Color.BLUE);for(UUID id:a.members.keySet()){Player p=Bukkit.getPlayer(id);if(p!=null)p.showBossBar(bar);}}
 private void hideBar(Arena a){net.kyori.adventure.bossbar.BossBar bar=bars.remove(a.game);if(bar!=null)for(Player p:Bukkit.getOnlinePlayers())p.hideBossBar(bar);}
 private void celebrate(Arena a,List<UUID> winners,String reason,String names){for(UUID id:a.members.keySet()){Player p=Bukkit.getPlayer(id);if(p!=null)title(p,winners.contains(id)?"§6§l승리!":"§e§l경기 종료","§f"+reason+" · "+names,3000);}
  for(UUID id:winners){Player p=Bukkit.getPlayer(id);if(p==null)continue;org.bukkit.entity.Firework fw=p.getWorld().spawn(p.getLocation().add(0,1,0),org.bukkit.entity.Firework.class,f->{org.bukkit.inventory.meta.FireworkMeta meta=f.getFireworkMeta();meta.addEffect(org.bukkit.FireworkEffect.builder().withColor(org.bukkit.Color.AQUA,org.bukkit.Color.YELLOW).with(org.bukkit.FireworkEffect.Type.STAR).withFlicker().build());meta.setPower(0);f.setFireworkMeta(meta);f.getPersistentDataContainer().set(tag,PersistentDataType.STRING,"fx");});a.entities.add(fw);}
  for(Player p:world.getPlayers())if(!a.members.containsKey(p.getUniqueId()))p.sendMessage("§7[미니게임] §b"+a.game.label+" §f"+reason+" · "+names);}
 private void hideStart(Arena a){a.phase=Phase.HIDING;a.deadline=System.nanoTime()+30_000_000_000L;Player seeker=Bukkit.getPlayer(a.seeker);for(Arena.Member m:a.members.values()){Player p=Bukkit.getPlayer(m.id);if(p==null)continue;if(m.id.equals(a.seeker)){kit(p,a);p.teleport(a.points.get("seeker"));p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS,650,0,false,false));}else{if(seeker!=null)seeker.hidePlayer(this,p);p.teleport(a.points.get("spawn"));p.sendMessage("§a30초 안에 숨으세요. 허용 블록 위에서 웅크리면 변장합니다");title(p,"§a§l숨으세요!","§f30초 · 허용 블록 위에서 웅크리면 변장",2000);}}}
 private void seekStart(Arena a){a.phase=Phase.PLAYING;a.deadline=System.nanoTime()+Math.max(30,getConfig().getInt("round-seconds",300))*1_000_000_000L;Player seeker=Bukkit.getPlayer(a.seeker);if(seeker!=null){seeker.removePotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS);seeker.teleport(a.points.get("seeker"));seeker.sendMessage("§c수색 시작! 위장 블록을 막대기로 공격하세요");title(seeker,"§c§l수색 시작!","§f막대기로 수상한 블록을 때리세요",2000);}}
 private void eliminate(Arena a,Arena.Member m,String why){if(!m.alive)return;m.alive=false;Player p=Bukkit.getPlayer(m.id);if(p!=null){undisguise(p,m);clean(p);p.setInvulnerable(true);p.getInventory().setItem(8,item(Material.COMPASS,"§b경기 나가기 메뉴"));p.teleport(a.points.get("spectator"));p.sendMessage("§e탈락 · "+why);title(p,"§c§l탈락","§f"+why+" · 관전석에서 계속 볼 수 있어요",2000);p.playSound(p.getLocation(),Sound.ENTITY_VILLAGER_NO,.6f,1f);}checkWin(a);}
 private void checkWin(Arena a){if(a.phase!=Phase.PLAYING&&a.phase!=Phase.HIDING&&a.phase!=Phase.PREVIEW)return;if(a.game==Game.HIDE){Arena.Member seeker=a.members.get(a.seeker);List<UUID> h=a.members.values().stream().filter(m->m.alive&&!m.id.equals(a.seeker)).map(m->m.id).toList();if(seeker==null||!seeker.alive){finish(a,h,"숨는 팀 승리 · 술래 이탈");return;}if(h.isEmpty())finish(a,List.of(a.seeker),"술래 승리");}
  else if(a.game==Game.RACE){if(a.alive()==0)finish(a,a.members.values().stream().filter(m->m.finished).sorted(Comparator.comparingLong(m->m.finish)).map(m->m.id).toList(),"완주 순위");}
  else if(a.alive()<=1)finish(a,a.members.values().stream().filter(m->m.alive).map(m->m.id).toList(),"최후의 생존자");}
 private void finish(Arena a,List<UUID> winners,String reason){if(a.phase==Phase.RESETTING||a.phase==Phase.ERROR)return;String names=winners.stream().map(id->{Player p=Bukkit.getPlayer(id);return p==null?id.toString().substring(0,8):p.getName();}).reduce((x,y)->x+", "+y).orElse("없음");for(UUID id:a.members.keySet()){Player p=Bukkit.getPlayer(id);if(p!=null){p.sendMessage("§6["+a.game.label+"] "+reason+" · "+names);p.playSound(p.getLocation(),Sound.ENTITY_PLAYER_LEVELUP,.4f,1);}}celebrate(a,winners,reason,names);hideBar(a);
  YamlConfiguration result=new YamlConfiguration();result.set("round",a.round.toString());result.set("game",a.key());result.set("ended",Instant.now().toString());result.set("winners",winners.stream().map(UUID::toString).toList());result.set("reason",reason);store.write(file("results/"+a.round+".yml"),result.saveToString());reset(a,reason,true);}
 private void reset(Arena a,String reason,boolean completed){if(a.phase==Phase.RESETTING)return;hideBar(a);if(a.dirty&&(a.game==Game.SAND||a.game==Game.ANVIL)&&a.template.isEmpty()){a.phase=Phase.ERROR;a.enabled=false;getLogger().severe("Missing original floor; retain dirty checkpoint and lock "+a.key());return;}a.phase=Phase.RESETTING;if(a.game==Game.ANVIL)clearAnvils(a);
  for(Arena.Member m:a.members.values()){Player p=Bukkit.getPlayer(m.id);if(p!=null){undisguise(p,m);home(p);}playing.remove(m.id);}a.members.clear();a.queue.clear();for(Entity e:a.entities)if(e.isValid())e.remove();a.entities.clear();a.warnings.clear();a.anvils.clear();a.anvilY.clear();a.seeker=null;a.wave=0;
  List<Map.Entry<String,String>> blocks=new ArrayList<>(a.template.entrySet());int[] at={0};
  Bukkit.getScheduler().runTaskTimer(this,task->{try{for(int n=0;n<256&&at[0]<blocks.size();n++,at[0]++){var e=blocks.get(at[0]);int[] p=xyz(e.getKey());world.getBlockAt(p[0],p[1],p[2]).setBlockData(Bukkit.createBlockData(e.getValue()),false);}if(at[0]>=blocks.size()){task.cancel();checkpoint(a,false).whenComplete((v,e)->later(()->{if(e!=null){a.phase=Phase.ERROR;getLogger().severe("Reset acknowledgment failed; arena remains locked");}else{a.dirty=false;a.phase=Phase.WAITING;getLogger().info("MINIGAME_RESET_COMPLETE "+a.key()+" reason="+reason);}}));}}catch(Exception e){task.cancel();a.phase=Phase.ERROR;getLogger().log(java.util.logging.Level.SEVERE,"Reset failed; checkpoint retained",e);}},1,1);
 }
 // 1.0.6: anyone outside a match who falls far below the lobby returns to it. 1.0.7: measured from the lobby height (the lobby is now on the ground).
 private void voidRescue(){if(lobby==null)return;for(Player p:world.getPlayers()){if(p.getLocation().getY()>=lobby.getY()-20||design(p)||arena(p)!=null||p.getGameMode()==GameMode.SPECTATOR)continue;p.setFallDistance(0);p.setVelocity(new Vector());p.teleport(lobby);p.sendMessage("§e아래로 떨어져서 로비로 돌아왔어요.");}}
 // 1.0.5: sand/anvil players start spread on a ring facing the centre instead of on one block.
 private Location scatter(Arena a,int i,int n){Location s=a.points.get("spawn").clone();Box f=a.regions.get("floor");if(n<2||f==null||(a.game!=Game.SAND&&a.game!=Game.ANVIL))return s;double r=a.game==Game.SAND?Math.min(8,(f.x2()-f.x1())/2.0-2):3,t=2*Math.PI*i/n;double x=Math.floor(s.getX()+Math.cos(t)*r)+.5,z=Math.floor(s.getZ()+Math.sin(t)*r)+.5;x=Math.max(f.x1()+.5,Math.min(f.x2()+.5,x));z=Math.max(f.z1()+.5,Math.min(f.z2()+.5,z));Location l=new Location(s.getWorld(),x,f.y1()+1,z);l.setYaw((float)Math.toDegrees(Math.atan2(-(s.getX()-x),s.getZ()-z)));return l;}
 // 1.0.5: anvils pile up like classic anvil-drop. Column height helpers and cleanup.
 private int columnTop(Arena a,int x,int z){Box floor=a.regions.get("floor");int top=floor.y1();for(int y=floor.y1()+1;y<=a.regions.get("arena").y2();y++)if(!world.getBlockAt(x,y,z).isPassable())top=y;return top;}
 private void clearAnvils(Arena a){Box floor=a.regions.get("floor");Box ar=a.regions.get("arena");if(floor==null||ar==null)return;int n=0;for(int x=floor.x1();x<=floor.x2();x++)for(int z=floor.z1();z<=floor.z2();z++)for(int y=floor.y1()+1;y<=ar.y2();y++){Block b=world.getBlockAt(x,y,z);if(b.getType()==Material.ANVIL||b.getType()==Material.CHIPPED_ANVIL||b.getType()==Material.DAMAGED_ANVIL){b.setType(Material.AIR,false);n++;}}if(n>0)getLogger().info("MINIGAME_ANVILS_CLEARED "+n);}
 private void anvilHits(Arena a,FallingBlock f,double previous,double current){Location l=f.getLocation();BoundingBox swept=new BoundingBox(l.getX()-.45,Math.min(previous,current),l.getZ()-.45,l.getX()+.45,Math.max(previous,current)+.98,l.getZ()+.45);for(Arena.Member m:new ArrayList<>(a.members.values())){Player p=Bukkit.getPlayer(m.id);if(m.alive&&p!=null&&p.getBoundingBox().expand(.02).overlaps(swept)){eliminate(a,m,"떨어지는 모루");if(a.phase!=Phase.PLAYING)return;}}}
 private void hazards(Arena a,long now){Box floor=a.regions.get("floor");for(var e:new ArrayList<>(a.anvils.entrySet())){FallingBlock f=e.getValue();if(!f.isValid()){a.anvils.remove(e.getKey());a.anvilY.remove(e.getKey());continue;}double y=f.getLocation().getY();anvilHits(a,f,a.anvilY.getOrDefault(e.getKey(),y),y);if(a.phase!=Phase.PLAYING)return;a.anvilY.put(e.getKey(),y);if(y<floor.y1()-1){f.remove();a.anvils.remove(e.getKey());a.anvilY.remove(e.getKey());}}for(int cell:a.warnings.keySet()){int wx=floor.x1()+cell%10,wz=floor.z1()+cell/10;world.spawnParticle(Particle.FLAME,wx+.5,columnTop(a,wx,wz)+1.1,wz+.5,2,.25,.05,.25,0);}
  if(a.phase!=Phase.PLAYING)return;
  for(int cell:new ArrayList<>(a.warnings.keySet()))if(now>=a.warnings.get(cell)){a.warnings.remove(cell);int x=floor.x1()+cell%10,z=floor.z1()+cell/10;String original=a.template.get(x+"_"+floor.y1()+"_"+z);world.getBlockAt(x,floor.y1(),z).setBlockData(Bukkit.createBlockData(original),false);FallingBlock f=world.spawnFallingBlock(new Location(world,x+.5,a.regions.get("arena").y2()-.5,z+.5),Material.ANVIL.createBlockData());f.setDropItem(false);f.setHurtEntities(false);f.setPersistent(false);f.setVelocity(new Vector(0,-GameRules.fallSpeed(a.wave),0));f.getPersistentDataContainer().set(tag,PersistentDataType.STRING,a.round.toString());a.entities.add(f);a.anvils.put(cell,f);a.anvilY.put(cell,f.getLocation().getY());}
  if(tick%15==0&&a.anvils.size()+a.warnings.size()<GameRules.MAX_HAZARDS){Set<Integer> busy=new HashSet<>(a.anvils.keySet());busy.addAll(a.warnings.keySet());int wave=a.wave++;long warn=GameRules.warnMillis(wave)*1_000_000L;List<Integer> cells=new ArrayList<>(GameRules.targets(random,Math.min(GameRules.hazardCount(wave,(int)a.alive()),GameRules.MAX_HAZARDS-busy.size()),busy));
   // 1.1.1: one anvil per wave aimed at the cell under a random live player (never the last free cell: targets() already keeps one clear).
   List<Arena.Member> live=a.members.values().stream().filter(m->m.alive).toList();if(!live.isEmpty()&&busy.size()+cells.size()<99){Player p=Bukkit.getPlayer(live.get(random.nextInt(live.size())).id);if(p!=null){int cx=p.getLocation().getBlockX()-floor.x1(),cz=p.getLocation().getBlockZ()-floor.z1();int cell=cz*10+cx;if(cx>=0&&cx<10&&cz>=0&&cz<10&&!busy.contains(cell)&&!cells.contains(cell))cells.add(cell);}}
   for(int cell:cells){int x=floor.x1()+cell%10,z=floor.z1()+cell/10;if(columnTop(a,x,z)>=a.regions.get("arena").y2()-3)continue;world.getBlockAt(x,floor.y1(),z).setType(Material.RED_CONCRETE,false);a.warnings.put(cell,now+warn);}}
 }
 /** 1.1.0 (2026-10-30): disguise = a block that exists only on the OTHER players' screens (sendBlockChange) while the hider's
  *  player entity is not sent to anyone. Nothing entity-like is left for ESP/hitbox cheats; the server world never changes.
  *  Crouch still for 3 s on an allowed floor block -> disguised; it stays without holding crouch; moving or crouching again ends it. */
 private void disguise(Player p,Arena a,Arena.Member m){if(m.blockAt!=null||m.id.equals(a.seeker)||!m.alive)return;Block under=p.getLocation().clone().subtract(0,.2,0).getBlock();if(!GameRules.DISGUISES.contains(under.getType().name())){p.sendMessage("§e돌·조약돌·판자·벽돌·책장·건초·이끼 블록 위에서 웅크리세요");return;}if(!p.isOnGround())return;Block body=p.getLocation().getBlock();if(!body.isPassable()||!body.getType().isAir())return;
  for(Arena.Member o:a.members.values())if(o!=m&&o.blockAt!=null&&o.blockAt.getBlock().equals(body)){p.sendMessage("§e이미 다른 사람이 변장한 자리예요");return;}
  m.anchor=p.getLocation().clone();m.blockAt=body.getLocation();m.look=under.getBlockData();for(Player viewer:Bukkit.getOnlinePlayers())if(viewer!=p){viewer.hidePlayer(this,p);if(viewer.getWorld()==world&&!viewer.getUniqueId().equals(a.seeker))viewer.sendBlockChange(m.blockAt,m.look);}m.blockShown=false;selfBlock(p,a,m);
  p.sendActionBar(Component.text("§a블록 변장 완료! §f움직이거나 다시 웅크리면 풀려요"));p.playSound(p.getLocation(),Sound.BLOCK_STONE_PLACE,.6f,1f);}
 private void undisguise(Player p,Arena.Member m){if(m.disguise!=null){m.disguise.remove();m.disguise=null;}Game g=playing.get(p.getUniqueId());Arena a=g==Game.HIDE?arenas.get(g):null;boolean gated=a!=null&&a.seeker!=null&&(a.phase==Phase.HIDING||a.phase==Phase.PLAYING)&&m.alive&&!m.id.equals(a.seeker);Player seeker=gated?Bukkit.getPlayer(a.seeker):null;if(m.blockAt!=null){Location at=m.blockAt;m.blockAt=null;m.look=null;BlockData real=at.getBlock().getBlockData();for(Player viewer:Bukkit.getOnlinePlayers())if(viewer.getWorld()==world&&(viewer!=seeker||m.blockShown))viewer.sendBlockChange(at,real);}m.blockShown=false;m.crouchSince=0;for(Player viewer:Bukkit.getOnlinePlayers())if(viewer!=seeker)viewer.showPlayer(this,p);}
 /** Re-sends every active disguise to the players who should see it (chunk reloads or a client-side dig would otherwise drop it). */
 private void refreshDisguises(Arena a){for(Arena.Member m:a.members.values())if(m.blockAt!=null){Player h=Bukkit.getPlayer(m.id);if(h!=null){if(m.disguise==null||!m.disguise.isValid())selfBlock(h,a,m);else m.disguise.setTicksLived(1);}for(Player viewer:world.getPlayers())if(viewer!=h&&!viewer.getUniqueId().equals(a.seeker)&&viewer.getLocation().distanceSquared(m.blockAt)<4096){viewer.sendBlockChange(m.blockAt,m.look);if(h!=null&&viewer.canSee(h))viewer.hidePlayer(this,h);}}}
 /** 1.1.2 (2026-11-01): the hider sees their own disguise as a still falling block no other client is sent. A real client block
  *  on their own cell would push them out and end the disguise; block displays are not drawn on Bedrock. */
 private void selfBlock(Player p,Arena a,Arena.Member m){if(m.disguise!=null&&m.disguise.isValid())m.disguise.remove();Location at=m.blockAt.clone().add(.5,0,.5);BlockData look=m.look;m.disguise=world.spawn(at,FallingBlock.class,f->{f.setVisibleByDefault(false);f.setPersistent(false);f.setGravity(false);f.setDropItem(false);f.setCancelDrop(true);f.setHurtEntities(false);f.setBlockData(look);f.getPersistentDataContainer().set(tag,PersistentDataType.STRING,"self-disguise");});p.showEntity(this,m.disguise);a.entities.add(m.disguise);}
 /** 1.1.2 (2026-11-01): the seeker is only sent what a straight line reaches: nothing while hiders run or blind time lasts, and a disguise
  *  or hider behind a wall stays off their client. Real blocks are re-sent at random so a mod that marks block updates cannot single a disguise out. */
 private void seekerView(Arena a,long now){if((a.phase!=Phase.HIDING&&a.phase!=Phase.PLAYING)||a.seeker==null)return;Player seeker=Bukkit.getPlayer(a.seeker);if(seeker==null)return;boolean seeking=a.phase==Phase.PLAYING&&seeker.getWorld()==world;Location eye=seeker.getEyeLocation();Sight.Solid solid=(x,y,z)->!world.isChunkLoaded(x>>4,z>>4)||world.getBlockAt(x,y,z).getType().isOccluding();
  for(Arena.Member m:a.members.values()){if(m.id.equals(a.seeker)||!m.alive)continue;Player h=Bukkit.getPlayer(m.id);if(h==null)continue;boolean block=m.blockAt!=null;Location at=block?m.blockAt:h.getLocation();if(seeking&&Sight.sees(solid,eye.getX(),eye.getY(),eye.getZ(),at.getX(),at.getY(),at.getZ(),block))m.seen=now;boolean show=seeking&&m.seen!=0&&now-m.seen<Sight.LINGER_NANOS;
   if(block){if(seeker.canSee(h))seeker.hidePlayer(this,h);if(show!=m.blockShown){m.blockShown=show;seeker.sendBlockChange(m.blockAt,show?m.look:m.blockAt.getBlock().getBlockData());}else if(show&&tick%40==0)seeker.sendBlockChange(m.blockAt,m.look);}
   else if(show!=seeker.canSee(h)){if(show)seeker.showPlayer(this,h);else seeker.hidePlayer(this,h);}}
  if(!seeking)return;Box area=a.regions.get("arena");var random=ThreadLocalRandom.current();for(int i=0;i<3;i++){int x=eye.getBlockX()+random.nextInt(-12,13),y=eye.getBlockY()+random.nextInt(-3,4),z=eye.getBlockZ()+random.nextInt(-12,13);if(area==null||!area.contains(x,y,z)||!world.isChunkLoaded(x>>4,z>>4))continue;Block b=world.getBlockAt(x,y,z);boolean disguised=false;for(Arena.Member m:a.members.values())if(m.blockAt!=null&&m.blockAt.getBlock().equals(b))disguised=true;if(!disguised)seeker.sendBlockChange(b.getLocation(),b.getBlockData());}}

 private void seekHit(Player p){Arena a=arena(p);if(a==null||a.game!=Game.HIDE||a.phase!=Phase.PLAYING||!p.getUniqueId().equals(a.seeker)||!kit(p.getInventory().getItemInMainHand()))return;long now=System.nanoTime();if(now-inputTimes.getOrDefault(p.getUniqueId(),0L)<300_000_000L)return;inputTimes.put(p.getUniqueId(),now);
  Location eye=p.getEyeLocation();Vector direction=eye.getDirection();var wall=world.rayTraceBlocks(eye,direction,3.25,FluidCollisionMode.NEVER,true);double max=wall==null?3.25:wall.getHitPosition().distance(eye.toVector())+.01;Arena.Member target=null;double distance=max;
  for(Arena.Member m:a.members.values())if(m.alive&&m.blockAt!=null){Location l=m.blockAt;var ray=new BoundingBox(l.getX(),l.getY(),l.getZ(),l.getX()+1,l.getY()+1,l.getZ()+1).rayTrace(eye.toVector(),direction,max);if(ray!=null){double d=ray.getHitPosition().distance(eye.toVector());if(d<distance){target=m;distance=d;}}}
  if(target!=null){Player h=Bukkit.getPlayer(target.id);if(++target.hits>=3)eliminate(a,target,"술래에게 발견됨");else if(h!=null)h.sendMessage("§c발견됨! "+target.hits+"/3 타격");p.playSound(p.getLocation(),Sound.ENTITY_EXPERIENCE_ORB_PICKUP,.5f,1.2f);}
 }
 private Arena arena(Player p){Game g=playing.get(p.getUniqueId());return g==null?null:arenas.get(g);}
 private boolean alive(Player p,Arena a){Arena.Member m=a==null?null:a.members.get(p.getUniqueId());return m!=null&&m.alive&&!m.finished;}
 private volatile Map<Game,Location> arrivalPoints=Map.of();

 private void refreshArrivalPoints() {
  var points=new EnumMap<Game,Location>(Game.class);
  for(var arena:arenas.values()){
   var wait=arena.points.get("wait");
   if(arena.enabled && safe(wait) && arena.in("queue",wait))points.put(arena.game,wait.clone());
  }
  arrivalPoints=Map.copyOf(points);
 }

 @EventHandler(priority=EventPriority.HIGHEST)
 public void initialGameSpawn(io.papermc.paper.event.player.AsyncPlayerSpawnLocationEvent event) {
  UUID id=event.getConnection().getProfile().getId();
  if(id==null || intents==null)return;
  try {
   Path intent=intents.resolve(id+".intent");
   if(!Files.isRegularFile(intent,LinkOption.NOFOLLOW_LINKS)||Files.size(intent)>512)return;
   var props=new Properties();
   try(var input=Files.newBufferedReader(intent)){props.load(input);}
   if(!"minigames".equals(props.getProperty("target")))return;
   String key=props.getProperty("intent","");
   if(!key.startsWith("game:"))return;
   long age=System.currentTimeMillis()-Long.parseLong(props.getProperty("at","0"));
   if(age < -5_000 || age > 60_000)return;
   Game game=Game.valueOf(key.substring(5).toUpperCase(Locale.ROOT));
   Location wait=arrivalPoints.get(game);
   if(wait!=null)event.setSpawnLocation(wait.clone());
  } catch(IOException|IllegalArgumentException ignored) {
   // The backend's main-thread join handler validates and consumes the intent.
  }
 }

 @EventHandler public void joined(PlayerJoinEvent e){Player p=e.getPlayer();Bukkit.getScheduler().runTaskLater(this,()->{if(!p.isOnline())return;prepareMenu(p);for(Arena a:arenas.values())for(Arena.Member m:a.members.values())if(m.blockAt!=null){Player h=Bukkit.getPlayer(m.id);if(h!=null)p.hidePlayer(this,h);p.sendBlockChange(m.blockAt,m.look);}if(!arrive(p)){spawnLobby(p);p.sendMessage("§b미니게임 로비 · 각 게임의 참가 방에 들어가면 참가 대기됩니다.");}Bukkit.getScheduler().runTaskLater(this,()->{if(p.isOnline())padReady.add(p.getUniqueId());},60);},20);}
 // 1.0.7: game pads in the hub's Game Center write "game:<sand|race|hide|anvil>"; the player lands straight in that game's queue room.
 private boolean arrive(Player p){if(intents==null)return false;String intent=Intents.take(intents,p.getUniqueId(),"minigames",60_000);if(intent==null||!intent.startsWith("game:"))return false;
  Game g;try{g=Game.valueOf(intent.substring(5).toUpperCase(Locale.ROOT));}catch(IllegalArgumentException ex){return false;}Arena a=arenas.get(g);Location wait=a==null?null:a.points.get("wait");
  cityEntries.add(p.getUniqueId());
  if(a==null||!a.enabled||!safe(wait)||(a.phase!=Phase.WAITING&&a.phase!=Phase.COUNTDOWN)){
   p.sendMessage("§e"+g.label+" 경기장은 지금 입장할 수 없어요.");requestHub(p);return true;
  }
  if(!p.teleport(wait)||!a.in("queue",p.getLocation())){
   p.sendMessage("§e참가 방 이동에 실패했어요.");requestHub(p);return true;
  }
  getLogger().info("CITY_DIRECT world="+p.getWorld().getName()+" game="+a.key());
  p.sendMessage("§b"+g.label+" §f참가 방에 도착했어요 · 빛 기둥 안에 있으면 대기열에 들어갑니다.");return true;}
 private void loadPads(){intents=Path.of(getConfig().getString("intent-dir","../shared/portal-intent")).toAbsolutePath().normalize();pads.clear();
  for(Map<?,?> m:getConfig().getMapList("pads")){try{String route=String.valueOf(m.get("route")),intent=m.get("intent")==null?"":String.valueOf(m.get("intent"));if(!route.equals("hub"))throw new IllegalArgumentException("route "+route);if(!intent.isEmpty()&&!Intents.WORD.matcher(intent).matches())throw new IllegalArgumentException("intent "+intent);
   Pad pad=new Pad(String.valueOf(m.get("name")),((Number)m.get("x1")).intValue(),((Number)m.get("y")).intValue(),((Number)m.get("z1")).intValue(),((Number)m.get("x2")).intValue(),((Number)m.get("z2")).intValue(),route,intent,String.valueOf(m.get("label")));
   for(Arena a:arenas.values())for(String r:List.of("arena","queue")){Box b=a.regions.get(r);if(b!=null&&b.overlaps(new Box(pad.x1(),pad.y(),pad.z1(),pad.x2(),pad.y()+2,pad.z2())))throw new IllegalArgumentException("pad overlaps "+a.key()+" "+r);}
   pads.add(pad);}catch(RuntimeException ex){getLogger().warning("MINIGAME_PAD_IGNORED "+m.get("name")+": "+ex.getMessage());}}
  getLogger().info("MINIGAME_PADS "+pads.size()+" intents="+intents);}
 // 1.0.8: walking onto a pad never changes server. A Java player whose saved position was on the lobby pad was sent straight back on
 // every join. Now the player must crouch (Shift) on the pad, and only after the join teleport (home/arrive) has happened.
 final Set<UUID> padReady=new HashSet<>();
 private void pads(){if(pads.isEmpty())return;long now=System.nanoTime();for(Player p:world.getPlayers()){UUID id=p.getUniqueId();Pad at=null;if(padReady.contains(id)&&!playing.containsKey(id)&&!design(p)&&p.getGameMode()!=GameMode.SPECTATOR)for(Pad pad:pads)if(pad.in(p.getLocation())){at=pad;break;}
  if(at!=null&&!p.isSneaking()){if(tick%20==0)p.sendActionBar(Component.text("§e웅크리면(Shift) §f"+at.label()+"§e(으)로 이동 · 그냥 서 있으면 이동하지 않아요"));at=null;}
  String before=onPad.get(id);if(at==null){onPad.remove(id);continue;}if(at.name().equals(before))continue;onPad.put(id,at.name());if(now-padAt.getOrDefault(id,0L)<3_000_000_000L)continue;padAt.put(id,now);
  try{Intents.write(intents,id,"hub",at.intent());leave(p,false);ByteArrayOutputStream b=new ByteArrayOutputStream();new DataOutputStream(b).writeUTF(at.route());p.sendPluginMessage(this,ROUTE_CHANNEL,b.toByteArray());p.sendMessage("§a"+at.label()+"(으)로 이동 요청 중…");getLogger().info("MINIGAME_PAD "+p.getName()+" "+at.name());}
  catch(IOException|RuntimeException ex){p.sendMessage("§c이동 요청에 실패했습니다");getLogger().warning("MINIGAME_PAD_FAILED "+ex);}}}
 @EventHandler public void quit(PlayerQuitEvent e){cityEntries.remove(e.getPlayer().getUniqueId());builders.remove(e.getPlayer().getUniqueId());onPad.remove(e.getPlayer().getUniqueId());padAt.remove(e.getPlayer().getUniqueId());padReady.remove(e.getPlayer().getUniqueId());leave(e.getPlayer(),false);inputTimes.remove(e.getPlayer().getUniqueId());throwsAt.remove(e.getPlayer().getUniqueId());directHits.remove(e.getPlayer().getUniqueId());}
 @EventHandler(priority=EventPriority.HIGHEST) public void damage(EntityDamageEvent e){if(!(e.getEntity() instanceof Player p)||p.getWorld()!=world)return;if(design(p))return;e.setCancelled(true);Arena a=arena(p);if(a==null||!alive(p,a))return;if(e.getCause()==EntityDamageEvent.DamageCause.LAVA||e.getCause()==EntityDamageEvent.DamageCause.VOID){if(a.game==Game.RACE){p.setFireTicks(0);p.teleport(a.members.get(p.getUniqueId()).checkpointAt);}else if(a.phase==Phase.PLAYING||a.phase==Phase.HIDING)eliminate(a,a.members.get(p.getUniqueId()),"용암/낙하");}
  if(e instanceof EntityDamageByEntityEvent hit&&hit.getDamager() instanceof Player s&&a.game==Game.HIDE&&a.phase==Phase.PLAYING&&s.getUniqueId().equals(a.seeker)&&!p.getUniqueId().equals(a.seeker)&&s.getLocation().distanceSquared(p.getLocation())<=10.5625&&s.hasLineOfSight(p)){long now=System.nanoTime();if(now-directHits.getOrDefault(s.getUniqueId(),0L)<300_000_000L)return;directHits.put(s.getUniqueId(),now);Arena.Member m=a.members.get(p.getUniqueId());if(m.blockAt==null&&++m.hits>=3)eliminate(a,m,"술래에게 발견됨");}}
 @EventHandler public void death(PlayerDeathEvent e){if(e.getPlayer().getWorld()==world){e.getDrops().clear();e.setDroppedExp(0);leave(e.getPlayer(),false);}}
 @EventHandler public void respawn(PlayerRespawnEvent e){if(e.getPlayer().getWorld()==world&&safe(lobby))e.setRespawnLocation(lobby);}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void broken(BlockBreakEvent e){Player p=e.getPlayer();if(p.getWorld()!=world||design(p))return;e.setCancelled(true);Arena a=arena(p);if(a!=null&&a.game==Game.SAND&&a.phase==Phase.PLAYING&&alive(p,a)&&a.in("floor",e.getBlock().getLocation())&&e.getBlock().getType()==Material.SAND&&p.getInventory().getItemInMainHand().getType()==Material.DIAMOND_SHOVEL&&kit(p.getInventory().getItemInMainHand())&&p.getEyeLocation().distanceSquared(e.getBlock().getLocation().add(.5,.5,.5))<=25)e.getBlock().setType(Material.AIR,false);}
 @EventHandler(ignoreCancelled=true) public void dig(BlockDamageEvent e){Arena a=arena(e.getPlayer());if(a!=null&&a.game==Game.SAND&&a.phase==Phase.PLAYING&&alive(e.getPlayer(),a)&&a.in("floor",e.getBlock().getLocation())&&e.getBlock().getType()==Material.SAND&&e.getItemInHand().getType()==Material.DIAMOND_SHOVEL&&kit(e.getItemInHand()))e.setInstaBreak(true);}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void physics(BlockPhysicsEvent e){if(e.getBlock().getWorld()==world&&e.getBlock().getType()==Material.SAND){Arena a=arenas.get(Game.SAND);if(a!=null&&a.in("floor",e.getBlock().getLocation()))e.setCancelled(true);}}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void falling(EntityChangeBlockEvent e){if(e.getEntity().getWorld()!=world)return;if(e.getEntity().getPersistentDataContainer().has(tag,PersistentDataType.STRING)){if(e.getEntity() instanceof FallingBlock f&&f.hasGravity()&&f.getBlockData().getMaterial()==Material.ANVIL){Arena a=arenas.get(Game.ANVIL);boolean keep=false;if(a!=null&&a.phase==Phase.PLAYING&&a.in("arena",e.getBlock().getLocation()))for(var entry:new ArrayList<>(a.anvils.entrySet()))if(entry.getValue()==f){anvilHits(a,f,a.anvilY.getOrDefault(entry.getKey(),f.getLocation().getY()),f.getLocation().getY());a.anvils.remove(entry.getKey());a.anvilY.remove(entry.getKey());keep=a.phase==Phase.PLAYING;break;}if(keep){world.playSound(e.getBlock().getLocation(),Sound.BLOCK_ANVIL_LAND,.5f,1f);return;}}e.setCancelled(true);if(e.getEntity() instanceof FallingBlock f2&&f2.hasGravity())f2.remove();return;}Arena a=arenas.get(Game.SAND);if(a!=null&&a.in("floor",e.getBlock().getLocation())&&e.getBlock().getType()==Material.SAND)e.setCancelled(true);}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void placed(BlockPlaceEvent e){if(e.getPlayer().getWorld()==world&&!design(e.getPlayer()))e.setCancelled(true);}
 // 1.0.3: right-clicking AIR arrives already cancelled (vanilla default), so ignoreCancelled hid the menu compass in the sky lobby.
 // The compass is handled for every action; everything else keeps the old "skip cancelled events" behaviour.
 @EventHandler(priority=EventPriority.HIGHEST) public void interact(PlayerInteractEvent e){Player p=e.getPlayer();if(p.getWorld()!=world){if(e.getHand()!=org.bukkit.inventory.EquipmentSlot.OFF_HAND&&e.getItem()!=null&&e.getItem().getType()==Material.COMPASS&&kit(e.getItem())){e.setCancelled(true);serverMenu(p);}return;}if(e.getHand()==org.bukkit.inventory.EquipmentSlot.OFF_HAND)return;if(e.getItem()!=null&&e.getItem().getType()==Material.COMPASS&&kit(e.getItem())){e.setCancelled(true);serverMenu(p);return;}if(e.isCancelled())return;if(design(p))return;if(e.getAction()==org.bukkit.event.block.Action.LEFT_CLICK_AIR||e.getAction()==org.bukkit.event.block.Action.LEFT_CLICK_BLOCK)seekHit(p);if(e.getClickedBlock()!=null&&e.getClickedBlock().getState() instanceof InventoryHolder)e.setCancelled(true);if(e.getItem()!=null&&(e.getItem().getType().name().endsWith("BUCKET")||e.getItem().getType()==Material.ENDER_PEARL||e.getItem().getType()==Material.FIREWORK_ROCKET))e.setCancelled(true);}
 @EventHandler public void swing(PlayerAnimationEvent e){seekHit(e.getPlayer());}
 @EventHandler public void sneak(PlayerToggleSneakEvent e){Arena a=arena(e.getPlayer());if(a==null||a.game!=Game.HIDE||(a.phase!=Phase.HIDING&&a.phase!=Phase.PLAYING))return;Arena.Member m=a.members.get(e.getPlayer().getUniqueId());if(m==null||!m.alive||m.id.equals(a.seeker))return;if(!e.isSneaking()){m.crouchSince=0;return;}if(m.blockAt!=null){undisguise(e.getPlayer(),m);return;}m.crouchSince=System.nanoTime();m.crouchAt=e.getPlayer().getLocation().clone();}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void launch(ProjectileLaunchEvent e){if(e.getEntity().getWorld()!=world||!(e.getEntity().getShooter() instanceof Player p)||design(p))return;Arena a=arena(p);if(!(e.getEntity() instanceof Snowball)||a==null||a.game!=Game.SAND||a.phase!=Phase.PLAYING||!alive(p,a)){e.setCancelled(true);return;}long now=System.nanoTime();if(now-throwsAt.getOrDefault(p.getUniqueId(),0L)<200_000_000L){e.setCancelled(true);return;}throwsAt.put(p.getUniqueId(),now);e.getEntity().getPersistentDataContainer().set(tag,PersistentDataType.STRING,a.round.toString());a.entities.add(e.getEntity());Bukkit.getScheduler().runTask(this,()->{if(p.isOnline()&&arena(p)==a&&alive(p,a))refill(p);});}
 @EventHandler public void hit(ProjectileHitEvent e){if(!(e.getEntity() instanceof Snowball s)||!s.getPersistentDataContainer().has(tag,PersistentDataType.STRING))return;if(e.getHitEntity() instanceof Player p&&s.getShooter() instanceof Player shooter){Arena a=arena(shooter);if(a!=null&&a.game==Game.SAND&&arena(p)==a&&alive(p,a)&&alive(shooter,a)&&!p.equals(shooter)){Vector v=s.getVelocity().clone().setY(0);if(v.lengthSquared()>.001)p.setVelocity(v.normalize().multiply(1.1).setY(.42));p.playSound(p.getLocation(),Sound.ENTITY_SNOWBALL_THROW,.6f,.7f);}}s.remove();}
 @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent e){if(!(e.getWhoClicked() instanceof Player p)||(p.getWorld()!=world&&!(e.getView().getTopInventory().getHolder() instanceof Menu)))return;if(design(p)&&!(e.getView().getTopInventory().getHolder() instanceof Menu))return;e.setCancelled(true);if(!(e.getView().getTopInventory().getHolder() instanceof Menu m)||e.getRawSlot()<0||e.getRawSlot()>=m.inv.getSize()||m.used)return;m.used=true;int slot=e.getRawSlot();Bukkit.getScheduler().runTask(this,()->{try{if(p.getOpenInventory().getTopInventory().getHolder()!=m)return;if(m.server&&slot==15)route(p);else if(m.server&&slot==11)hubRoute(p);else if(slot==35)p.closeInventory();else if(m.exit&&slot==31)leave(p,true);else if(slot==30)route(p);else if(slot==32&&!m.server&&!m.exit)hubRoute(p);else if(m.games.containsKey(slot))join(p,arenas.get(m.games.get(slot)));}finally{m.used=false;}});}
 @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent e){if(e.getWhoClicked() instanceof Player p&&(p.getWorld()==world||e.getView().getTopInventory().getHolder() instanceof Menu)&&(!design(p)||e.getView().getTopInventory().getHolder() instanceof Menu))e.setCancelled(true);}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void drop(PlayerDropItemEvent e){if(e.getPlayer().getWorld()==world&&!design(e.getPlayer()))e.setCancelled(true);}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void pickup(EntityPickupItemEvent e){if(e.getEntity() instanceof Player p&&p.getWorld()==world&&!design(p))e.setCancelled(true);}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void commands(PlayerCommandPreprocessEvent e){Player p=e.getPlayer();if(p.getWorld()!=world||admin(p))return;String c=e.getMessage().split(" ")[0].toLowerCase(Locale.ROOT);if(!Set.of("/mg","/minigame","/미니게임","/miniservermenu","/서버메뉴","/메뉴","/menu","/help","/msg","/tell","/r").contains(c)){e.setCancelled(true);p.sendMessage("§e미니게임에서는 /mg 메뉴를 이용해 주세요");}}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void portal(PlayerPortalEvent e){if(e.getPlayer().getWorld()==world)e.setCancelled(true);}
 @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void explosion(EntityExplodeEvent e){if(e.getEntity().getWorld()==world){e.blockList().clear();e.setCancelled(true);}}
}
