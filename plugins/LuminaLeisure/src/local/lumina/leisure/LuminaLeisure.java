package local.lumina.leisure;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.*;
import org.bukkit.block.data.Ageable;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.floodgate.util.UiProfile;
import static local.lumina.leisure.LeisureModel.*;

/** Event-driven optional activities. Never spawns entities, sends fake chunks or changes combat/money/items. */
public final class LuminaLeisure extends JavaPlugin implements Listener {
    private LeisureStore store;
    private Set<String> worlds;
    private final Map<UUID,Long> biomeSamples=new ConcurrentHashMap<>(),menuTimes=new ConcurrentHashMap<>();
    private static final Map<Activity,String> LABELS=Map.of(Activity.FISH,"낚시",Activity.FARM,"농사",Activity.HUNT,"몬스터 사냥",Activity.EXPLORE,"생물군계 탐험",Activity.FOOD,"다양한 음식",Activity.ADVANCEMENT,"발전 과제");
    private static final Map<Activity,Material> ICONS=Map.of(Activity.FISH,Material.FISHING_ROD,Activity.FARM,Material.WHEAT,Activity.HUNT,Material.IRON_SWORD,Activity.EXPLORE,Material.COMPASS,Activity.FOOD,Material.COOKED_BEEF,Activity.ADVANCEMENT,Material.KNOWLEDGE_BOOK);
    private static final Map<String,String> FISH=ordered("COD","대구","SALMON","연어","TROPICAL_FISH","열대어","PUFFERFISH","복어");
    private static final Map<String,String> CROPS=ordered("WHEAT","밀","CARROTS","당근","POTATOES","감자","BEETROOTS","사탕무","NETHER_WART","네더 사마귀","COCOA","코코아","SWEET_BERRY_BUSH","달콤한 열매");
    private static final Map<String,String> MOBS=ordered("ZOMBIE","좀비","SKELETON","스켈레톤","CREEPER","크리퍼","SPIDER","거미","CAVE_SPIDER","동굴 거미","ENDERMAN","엔더맨","DROWNED","드라운드","HUSK","허스크","STRAY","스트레이","WITCH","마녀","BLAZE","블레이즈","MAGMA_CUBE","마그마 큐브","GHAST","가스트","PIGLIN_BRUTE","피글린 야수","WITHER_SKELETON","위더 스켈레톤","SLIME","슬라임");
    private static final Map<String,String> FOODS=ordered("BREAD","빵","APPLE","사과","BAKED_POTATO","구운 감자","CARROT","당근","BEETROOT","사탕무","COOKED_BEEF","스테이크","COOKED_PORKCHOP","구운 돼지고기","COOKED_CHICKEN","구운 닭고기","COOKED_MUTTON","구운 양고기","COOKED_RABBIT","구운 토끼고기","COOKED_COD","구운 대구","COOKED_SALMON","구운 연어","MELON_SLICE","수박 조각","SWEET_BERRIES","달콤한 열매","GLOW_BERRIES","발광 열매","COOKIE","쿠키","PUMPKIN_PIE","호박 파이","MUSHROOM_STEW","버섯 스튜","RABBIT_STEW","토끼 스튜","BEETROOT_SOUP","비트 수프");
    private static final Map<String,String> BIOMES=ordered("plains","평원","forest","숲","birch_forest","자작나무 숲","dark_forest","어두운 숲","taiga","타이가","snowy_plains","눈 덮인 평원","desert","사막","savanna","사바나","jungle","정글","bamboo_jungle","대나무 정글","swamp","늪","mangrove_swamp","맹그로브 늪","badlands","악지","cherry_grove","벚나무 숲","meadow","목초지","beach","해변","ocean","바다","lush_caves","무성한 동굴","dripstone_caves","점적석 동굴","deep_dark","깊은 어둠","nether_wastes","네더 황무지","crimson_forest","진홍빛 숲","warped_forest","뒤틀린 숲","the_end","엔드");
    private enum Page { MAIN, DAILY, WEEKLY, FISH, EXPLORE, FARM, HUNT, FOOD, BADGES, STATS }
    private static final class View implements InventoryHolder {
        final UUID owner; final Page page; final boolean pocket; final Map<Integer,String> badges=new HashMap<>();
        final Map<Integer,Integer> actions=new HashMap<>();
        Inventory inventory; boolean used;
        View(Player p,Page page,boolean pocket){owner=p.getUniqueId();this.page=page;this.pocket=pocket;}
        @Override public Inventory getInventory(){return inventory;}
        int back(){return pocket?30:45;} int refresh(){return pocket?32:49;} int close(){return pocket?35:53;}
        int slot(int index){return pocket?6+index:10+(index/7)*9+(index%7);}
        int card(int index){return pocket?index*3:9+(index/3)*9+(index%3)*3;}
    }
    private static Map<String,String> ordered(String... pairs){Map<String,String> result=new LinkedHashMap<>();for(int n=0;n<pairs.length;n+=2)result.put(pairs[n],pairs[n+1]);return Collections.unmodifiableMap(result);}
    private LocalDate today(){return LocalDate.now(ZONE);}
    @Override public void onEnable(){
        try {
            saveDefaultConfig(); worlds=Set.copyOf(getConfig().getStringList("survival-worlds"));
            if(worlds.isEmpty())throw new IllegalStateException("survival-worlds must be explicit");
            store=new LeisureStore(getDataFolder().toPath().resolve("players"),message->getLogger().warning(message));
            getServer().getPluginManager().registerEvents(this,this);
            getLogger().info("Leisure ready: /luminafun; optional records and badges only, no currency/item rewards.");
        }catch(Exception ex){getLogger().severe("Leisure disabled safely: "+ex.getClass().getSimpleName());getServer().getPluginManager().disablePlugin(this);}
    }
    @Override public void onDisable(){if(store!=null)store.close();biomeSamples.clear();menuTimes.clear();}
    private boolean eligible(Player p){return p.isOnline()&&p.getGameMode()==GameMode.SURVIVAL&&worlds.contains(p.getWorld().getName());}
    private Progress progress(Player p){return store.get(p.getUniqueId(),today());}
    private void observe(Player p,Activity activity,String value){
        if(!eligible(p))return;Progress progress=progress(p);if(progress==null)return;
        Update result=progress.observe(activity,value,today());store.changed(p.getUniqueId());
        if(!progress.notifications())return;
        if(!result.daily().isEmpty())p.sendMessage("§a[놀거리] 오늘의 도전 달성 · 기록 점수 +5");
        if(!result.weekly().isEmpty())p.sendMessage("§b[놀거리] 이번 주 목표 달성 · 기록 점수 +20");
        for(Badge badge:result.badges())p.sendMessage("§e[놀거리] 새 배지: "+badge.label()+" · /놀거리");
        if(!result.daily().isEmpty()||!result.weekly().isEmpty()||!result.badges().isEmpty())p.playSound(p.getLocation(),Sound.ENTITY_EXPERIENCE_ORB_PICKUP,0.3f,1.3f);
    }
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(!(sender instanceof Player p)){sender.sendMessage("플레이어 전용: /luminafun");return true;}
        // Entity scheduler owns every inventory and Player API operation, including command callbacks.
        p.getScheduler().run(this,task->{
            if(args.length==1&&args[0].equalsIgnoreCase("알림")){Progress data=progress(p);if(data!=null){data.toggleNotifications();store.changed(p.getUniqueId());}}
            open(p,args.length==1&&args[0].equalsIgnoreCase("badges")?Page.BADGES:Page.MAIN);
        },()->{});return true;
    }
    private boolean pocket(Player p){
        try{var user=FloodgateApi.getInstance().getPlayer(p.getUniqueId());return user!=null&&user.getUiProfile()==UiProfile.POCKET;}
        catch(LinkageError|RuntimeException ex){return false;}
    }
    private ItemStack icon(Material material,String name,String... lines){
        ItemStack item=new ItemStack(material);var meta=item.getItemMeta();meta.setDisplayName(name);meta.setLore(Arrays.asList(lines));item.setItemMeta(meta);return item;
    }
    private String count(Map<Activity,Integer> values,Activity a){return Integer.toString(values.getOrDefault(a,0));}
    private String badgeLabel(String id){return BADGES.stream().filter(b->b.id().equals(id)).map(Badge::label).findFirst().orElse("미선택");}
    private void open(Player p,Page page){
        long now=System.nanoTime(),last=menuTimes.getOrDefault(p.getUniqueId(),0L);
        if(now-last<150_000_000L)return;menuTimes.put(p.getUniqueId(),now);
        Progress progress=progress(p);if(progress==null){p.sendMessage("§e놀거리 기록 확인이 필요합니다. 기존 기록을 덮어쓰지 않았으니 운영진에게 알려주세요.");return;}
        LeisureModel.View data=progress.view(today());store.changed(p.getUniqueId());
        View view=new View(p,page,pocket(p));view.inventory=Bukkit.createInventory(view,view.pocket?36:54,"루미나 · "+title(page));
        decorate(view,data);
        if(page==Page.MAIN)main(view,data);
        else if(page==Page.DAILY||page==Page.WEEKLY)goals(view,data,page==Page.WEEKLY);
        else if(page==Page.BADGES)badges(view,data);
        else if(page==Page.STATS)stats(view,data);
        else collection(view,data,page);
        view.inventory.setItem(view.back(),icon(Material.ARROW,"§f"+(page==Page.MAIN?"서버 메뉴로":"놀거리 목록으로")));
        view.inventory.setItem(view.refresh(),icon(Material.CLOCK,"§b새로 확인","§7실시간 기록을 다시 확인합니다","§7자동 갱신·화려한 효과 없이 가볍게 표시"));
        view.inventory.setItem(view.close(),icon(Material.BARRIER,"§c닫기"));
        int info=view.pocket?31:47;
        view.inventory.setItem(info,icon(Material.BOOK,"§f나의 모험 기록","§e기록 점수 "+data.marks()+"점 · 배지 "+data.badges().size()+" / "+BADGES.size(),"§7선택 배지: "+badgeLabel(data.favorite()),"§7기록 점수는 루미가 아닙니다 · 능력 보너스 없음"));
        // Same-page refresh keeps the existing window ID; reduces Bedrock inventory reopen traffic.
        Inventory current=p.getOpenInventory().getTopInventory();
        if(current.getHolder() instanceof View old&&old.owner.equals(view.owner)&&old.page==page&&old.pocket==view.pocket){
            old.badges.clear();old.badges.putAll(view.badges);old.actions.clear();old.actions.putAll(view.actions);
            for(int slot=0;slot<current.getSize();slot++)if(!Objects.equals(current.getItem(slot),view.inventory.getItem(slot)))current.setItem(slot,view.inventory.getItem(slot));
        }else p.openInventory(view.inventory);
    }
    private String title(Page page){return switch(page){case MAIN->"작은 모험";case DAILY->"오늘의 도전";case WEEKLY->"이번 주 목표";case FISH->"낚시 도감";case EXPLORE->"탐험 도감";case FARM->"수확 기록";case HUNT->"몬스터 도감";case FOOD->"음식 도감";case BADGES->"내 배지";case STATS->"나의 기록";};}
    private String model(Page page){return switch(page){case MAIN->"overview";case DAILY->"daily";case WEEKLY->"weekly";case FISH->"fish";case EXPLORE->"explore";case FARM->"farm";case HUNT->"hunt";case FOOD->"food";case BADGES->"badges";case STATS->"stats";};}
    private void picture(View view,int start,String model,String name,String... lines){
        String[] parts={"left","center","right"};
        for(int part=0;part<3;part++){
            ItemStack item=icon(Material.PAPER,name,lines);var meta=item.getItemMeta();
            meta.setItemModel(new NamespacedKey("lumina","leisure_"+model+"_"+parts[part]));item.setItemMeta(meta);
            view.inventory.setItem(start+part,item);
        }
    }
    private void decorate(View view,LeisureModel.View data){
        ItemStack background=icon(Material.GRAY_STAINED_GLASS_PANE," ");
        for(int slot=0;slot<view.inventory.getSize();slot++)view.inventory.setItem(slot,background);
        if(view.page!=Page.MAIN){
            picture(view,view.pocket?0:1,model(view.page),"§f"+title(view.page),"§7"+pageSummary(view.page,data),"§7도감은 실제 행동으로 자동 기록됩니다");
            view.inventory.setItem(view.pocket?4:6,icon(Material.SPYGLASS,"§e"+pageSummary(view.page,data),"§7아이콘을 누르면 이름·조건·진행도를 확인합니다","§7아래 화살표: 목록으로 · 시계: 새로 확인"));
        }else if(!view.pocket){
            view.inventory.setItem(4,icon(Material.COMPASS,"§b작은 모험","§f매일의 도전과 나만의 수집 기록","§7원하는 그림 버튼의 어느 부분을 눌러도 열립니다"));
        }
    }
    private String pageSummary(Page page,LeisureModel.View data){
        if(page==Page.DAILY||page==Page.WEEKLY){boolean weekly=page==Page.WEEKLY;return "완료 "+(weekly?data.weeklyDone():data.dailyDone()).size()+" / 3 · "+(weekly?"월요일 0시 변경":"매일 0시 변경");}
        if(page==Page.BADGES)return "해금 "+data.badges().size()+" / "+BADGES.size()+" · 선택: "+badgeLabel(data.favorite());
        if(page==Page.STATS)return "나만의 누적 기록 · 점수 "+data.marks()+"점";
        Activity activity=switch(page){case FISH->Activity.FISH;case EXPLORE->Activity.EXPLORE;case FARM->Activity.FARM;case HUNT->Activity.HUNT;case FOOD->Activity.FOOD;default->null;};
        return activity==null?"기록 점수 "+data.marks()+"점":"발견 "+data.seen().getOrDefault(activity,Set.of()).size()+"종 · 누적 "+count(data.totals(),activity);
    }
    private String bar(int amount,int target){int filled=(int)Math.min(12,(long)Math.max(0,amount)*12/Math.max(1,target));return "§a"+"▰".repeat(filled)+"§8"+"▱".repeat(12-filled);}
    private void main(View view,LeisureModel.View data){
        String[] names={"오늘의 도전","이번 주 목표","낚시 도감","탐험 도감","수확 기록","몬스터 도감","음식 도감","내 배지","나의 기록","달성 알림"};
        String[] details={"매일 다른 선택 도전 3개 · 필수 숙제 아님","월요일 0시(한국 시간)에 변경","직접 낚은 물고기 4종과 누적 기록","생물군계 방문 · 좌표 이력 저장 안 함","다 자란 작물만 기록","동물·주민·플레이어 처치는 제외","음식을 실제로 먹으면 수집","보유 배지를 눌러 프로필에 선택","모든 기록은 이 기능 적용 이후부터",data.notifyPlayer()?"개인 달성 알림 켜짐 · 클릭하면 끄기":"개인 달성 알림 꺼짐 · 클릭하면 켜기"};
        Page[] pages={Page.DAILY,Page.WEEKLY,Page.FISH,Page.EXPLORE,Page.FARM,Page.HUNT,Page.FOOD,Page.BADGES,Page.STATS};
        for(int n=0;n<names.length;n++){
            int start=view.card(n);String asset=n==9?(data.notifyPlayer()?"notify_on":"notify_off"):model(pages[n]);
            String status=n==9?(data.notifyPlayer()?"§a알림 켜짐 · 클릭해 끄기":"§7알림 꺼짐 · 클릭해 켜기"):"§f"+pageSummary(pages[n],data);
            picture(view,start,asset,"§b"+names[n],status,"§7"+details[n],"§e그림 버튼을 누르면 "+(n==9?"변경":"열기"));
            for(int part=0;part<3;part++)view.actions.put(start+part,n);
        }
    }
    private void goals(View view,LeisureModel.View data,boolean weekly){
        List<Goal> goals=LeisureModel.goals(data.day(),weekly);Map<Activity,Integer> counts=weekly?data.weekly():data.daily();Set<Activity> done=weekly?data.weeklyDone():data.dailyDone();
        for(int n=0;n<goals.size();n++){
            Goal goal=goals.get(n);int amount=counts.getOrDefault(goal.activity(),0);boolean completed=done.contains(goal.activity());
            int start=view.pocket?6+n*6:10+n*9;
            picture(view,start,goal.activity().name().toLowerCase(Locale.ROOT),(completed?"§a완료 · ":"§e도전 · ")+LABELS.get(goal.activity()),
                "§f진행: "+Math.min(amount,goal.target())+" / "+goal.target(),bar(amount,goal.target()),"§7"+description(goal.activity()));
            view.inventory.setItem(start+3,icon(completed?Material.LIME_DYE:Material.ORANGE_DYE,(completed?"§a완료":"§e진행 중")+" · "+Math.min(amount,goal.target())+" / "+goal.target(),
                "§f진행: "+Math.min(amount,goal.target())+" / "+goal.target(),
                bar(amount,goal.target()),
                completed?"§a기록 점수가 자동 반영되었습니다":"§e앞으로 "+Math.max(0,goal.target()-amount)+(goal.activity()==Activity.EXPLORE||goal.activity()==Activity.FOOD?"종":"회")+" 더 도전하기",
                "§7"+description(goal.activity()),"§7완료 시 기록 점수 +"+(weekly?20:5)+" · 자동 반영","§8루미·아이템·강화권을 지급하는 기능이 아닙니다"));
        }
        view.inventory.setItem(view.slot(5),icon(Material.CLOCK,"§f기준 기간",weekly?"§7"+data.week()+" ~ "+data.week().plusDays(6):"§7"+data.day(),"§7한국 시간 0시 기준 · 놓친 날의 불이익 없음","§7같은 생물군계·음식은 기간마다 한 번만 인정"));
    }
    private String description(Activity activity){return switch(activity){case FISH->"낚싯대로 직접 물고기 낚기";case FARM->"다 자란 작물 수확하기";case HUNT->"도감 대상 몬스터 처치하기";case EXPLORE->"서로 다른 생물군계 방문하기";case FOOD->"서로 다른 도감 음식을 먹기";case ADVANCEMENT->"레시피를 제외한 발전 과제 완료";};}
    private Material collectionIcon(Activity activity,String key){
        if(activity==Activity.EXPLORE)return switch(key){
            case "forest","dark_forest"->Material.OAK_SAPLING;case "birch_forest"->Material.BIRCH_SAPLING;case "taiga"->Material.SPRUCE_SAPLING;
            case "snowy_plains"->Material.SNOW_BLOCK;case "desert","beach"->Material.SAND;case "savanna"->Material.ACACIA_SAPLING;
            case "jungle"->Material.JUNGLE_SAPLING;case "bamboo_jungle"->Material.BAMBOO;case "swamp"->Material.LILY_PAD;
            case "mangrove_swamp"->Material.MANGROVE_PROPAGULE;case "badlands"->Material.RED_SAND;case "cherry_grove"->Material.CHERRY_SAPLING;
            case "meadow"->Material.DANDELION;case "ocean"->Material.KELP;case "lush_caves"->Material.MOSS_BLOCK;
            case "dripstone_caves"->Material.POINTED_DRIPSTONE;case "deep_dark"->Material.SCULK;case "nether_wastes"->Material.NETHERRACK;
            case "crimson_forest"->Material.CRIMSON_FUNGUS;case "warped_forest"->Material.WARPED_FUNGUS;case "the_end"->Material.END_STONE;default->Material.GRASS_BLOCK;};
        String materialKey=activity==Activity.HUNT?key+"_SPAWN_EGG":switch(key){case "CARROTS"->"CARROT";case "POTATOES"->"POTATO";case "BEETROOTS"->"BEETROOT";case "COCOA"->"COCOA_BEANS";case "SWEET_BERRY_BUSH"->"SWEET_BERRIES";default->key;};
        Material material=Material.matchMaterial(materialKey);return material==null?ICONS.get(activity):material;
    }
    private void collection(View view,LeisureModel.View data,Page page){
        Activity activity=switch(page){case FISH->Activity.FISH;case EXPLORE->Activity.EXPLORE;case FARM->Activity.FARM;case HUNT->Activity.HUNT;case FOOD->Activity.FOOD;default->throw new IllegalArgumentException();};
        Map<String,String> catalog=switch(activity){case FISH->FISH;case EXPLORE->BIOMES;case FARM->CROPS;case HUNT->MOBS;case FOOD->FOODS;default->throw new IllegalArgumentException();};
        Set<String> seen=data.seen().getOrDefault(activity,Set.of());int n=0;
        for(var entry:catalog.entrySet()){
            String key=activity==Activity.EXPLORE?"minecraft:"+entry.getKey():entry.getKey().toLowerCase(Locale.ROOT);boolean found=seen.contains(key);
            Material material=collectionIcon(activity,entry.getKey());
            view.inventory.setItem(view.slot(n++),icon(material,
                (found?"§a✓ 발견 · ":"§7미발견 · ")+entry.getValue(),found?"§a기록 완료":"§e"+description(activity),"§7회색 창이 아닌 각 종류의 그림으로 확인합니다","§8전체 누적: "+count(data.totals(),activity)+(activity==Activity.EXPLORE||activity==Activity.FOOD?"종":"회")));
        }
    }
    private void badges(View view,LeisureModel.View data){
        int n=0;for(Badge badge:BADGES){boolean owned=data.badges().contains(badge.id());int value=badge.distinct()?data.seen().getOrDefault(badge.activity(),Set.of()).size():data.totals().getOrDefault(badge.activity(),0);
            int slot=view.slot(n++);view.badges.put(slot,badge.id());
            ItemStack item=icon(owned?ICONS.get(badge.activity()):Material.GRAY_DYE,(owned?"§e해금 · ":"§7잠김 · ")+badge.label(),"§7"+LABELS.get(badge.activity())+" "+badge.target()+(badge.distinct()?"종":"회"),"§f진행: "+Math.min(value,badge.target())+" / "+badge.target(),bar(value,badge.target()),owned?(badge.id().equals(data.favorite())?"§b현재 프로필 배지 · 클릭하면 해제":"§a클릭하면 놀거리 프로필에 표시"):"§7조건을 달성하면 자동 해금 · 능력·루미 보너스 없음");
            if(badge.id().equals(data.favorite())){var meta=item.getItemMeta();meta.setEnchantmentGlintOverride(true);item.setItemMeta(meta);}view.inventory.setItem(slot,item);
        }
    }
    private void stats(View view,LeisureModel.View data){int n=0;for(Activity a:Activity.values())view.inventory.setItem(view.slot(n++),icon(ICONS.get(a),"§b"+LABELS.get(a),"§f누적: "+count(data.totals(),a),"§7서로 다른 종류: "+data.seen().getOrDefault(a,Set.of()).size(),"§7오늘: "+count(data.daily(),a)+" · 이번 주: "+count(data.weekly(),a)));}
    @EventHandler(priority=EventPriority.HIGHEST)public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof View view))return;
        event.setCancelled(true);if(!(event.getWhoClicked() instanceof Player p)||!view.owner.equals(p.getUniqueId())||view.used||event.getRawSlot()<0||event.getRawSlot()>=view.inventory.getSize())return;
        int slot=event.getRawSlot();view.used=true;
        p.getScheduler().run(this,task->{try{if(p.getOpenInventory().getTopInventory().getHolder()!=view)return;act(p,view,slot);}finally{view.used=false;}},()->{view.used=false;});
    }
    private void act(Player p,View view,int slot){
        if(slot==view.close()){p.closeInventory();return;}
        if(slot==view.back()){if(view.page==Page.MAIN){p.closeInventory();Bukkit.dispatchCommand(p,"menu");}else open(p,Page.MAIN);return;}
        if(slot==view.refresh()){open(p,view.page);return;}
        if(view.page==Page.MAIN){
            Page[] pages={Page.DAILY,Page.WEEKLY,Page.FISH,Page.EXPLORE,Page.FARM,Page.HUNT,Page.FOOD,Page.BADGES,Page.STATS};
            Integer action=view.actions.get(slot);if(action==null)return;
            if(action<pages.length){open(p,pages[action]);return;}
            if(action==9){Progress progress=progress(p);if(progress!=null){progress.toggleNotifications();store.changed(p.getUniqueId());open(p,Page.MAIN);}}
        }else if(view.page==Page.BADGES&&view.badges.containsKey(slot)){
            Progress progress=progress(p);if(progress!=null){String id=view.badges.get(slot);progress.favorite(id.equals(progress.view(today()).favorite())?"":id);store.changed(p.getUniqueId());open(p,Page.BADGES);}
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST)public void drag(InventoryDragEvent event){if(event.getView().getTopInventory().getHolder() instanceof View)event.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void fish(PlayerFishEvent event){
        if(event.getState()!=PlayerFishEvent.State.CAUGHT_FISH||!(event.getCaught() instanceof Item item))return;
        String type=item.getItemStack().getType().name();if(FISH.containsKey(type))observe(event.getPlayer(),Activity.FISH,type.toLowerCase(Locale.ROOT));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void farm(BlockBreakEvent event){
        if(!event.isDropItems()||!CROPS.containsKey(event.getBlock().getType().name()))return;
        if(event.getBlock().getBlockData() instanceof Ageable age&&age.getAge()==age.getMaximumAge())observe(event.getPlayer(),Activity.FARM,event.getBlock().getType().name().toLowerCase(Locale.ROOT));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void harvest(PlayerHarvestBlockEvent event){
        if(event.getHarvestedBlock().getType()==Material.SWEET_BERRY_BUSH&&!event.getItemsHarvested().isEmpty())observe(event.getPlayer(),Activity.FARM,"sweet_berry_bush");
    }
    @EventHandler(priority=EventPriority.MONITOR)public void hunt(EntityDeathEvent event){
        Player killer=event.getEntity().getKiller();String type=event.getEntityType().name();
        if(killer!=null&&MOBS.containsKey(type))killer.getScheduler().run(this,task->observe(killer,Activity.HUNT,type.toLowerCase(Locale.ROOT)),()->{});
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void food(PlayerItemConsumeEvent event){String type=event.getItem().getType().name();if(FOODS.containsKey(type))observe(event.getPlayer(),Activity.FOOD,type.toLowerCase(Locale.ROOT));}
    @EventHandler(priority=EventPriority.MONITOR)public void advancement(PlayerAdvancementDoneEvent event){String key=event.getAdvancement().getKey().toString();if(key.startsWith("minecraft:")&&!key.startsWith("minecraft:recipes/"))observe(event.getPlayer(),Activity.ADVANCEMENT,key);}
    private void sampleBiome(Player p){
        if(!eligible(p))return;long now=System.nanoTime(),last=biomeSamples.getOrDefault(p.getUniqueId(),0L);if(now-last<1_000_000_000L)return;biomeSamples.put(p.getUniqueId(),now);
        // Read only the player's own loaded location on their entity scheduler; never inspect destination regions.
        p.getScheduler().run(this,task->{if(eligible(p))observe(p,Activity.EXPLORE,p.getLocation().getBlock().getBiome().getKey().toString());},()->{});
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void move(PlayerMoveEvent event){
        if(event.getTo()==null)return;
        if((event.getFrom().getBlockX()>>4)!=(event.getTo().getBlockX()>>4)||(event.getFrom().getBlockZ()>>4)!=(event.getTo().getBlockZ()>>4))sampleBiome(event.getPlayer());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void teleport(PlayerTeleportEvent event){sampleBiome(event.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR)public void world(PlayerChangedWorldEvent event){sampleBiome(event.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR)public void join(PlayerJoinEvent event){
        Player p=event.getPlayer();p.getScheduler().runDelayed(this,task->{sampleBiome(p);p.sendMessage(Component.text("§b[놀거리] §f오늘의 도전·도감·배지 보기 §e[열기]").clickEvent(ClickEvent.runCommand("/luminafun")));},()->{},80L);
    }
    @EventHandler public void quit(PlayerQuitEvent event){biomeSamples.remove(event.getPlayer().getUniqueId());menuTimes.remove(event.getPlayer().getUniqueId());}
}
