package local.lumina.leisure;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** No inventory, money, player location history or server API access. */
final class LeisureModel {
    static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    enum Activity { FISH, FARM, HUNT, EXPLORE, FOOD, ADVANCEMENT }
    record Goal(Activity activity, int target) {}
    record Badge(String id, String label, Activity activity, int target, boolean distinct) {}
    static final List<Badge> BADGES = List.of(
        new Badge("first_fish","첫 입질",Activity.FISH,1,false),
        new Badge("angler","느긋한 낚시꾼",Activity.FISH,50,false),
        new Badge("angler_master","물가의 단골",Activity.FISH,250,false),
        new Badge("four_fish","네 가지 물고기",Activity.FISH,4,true),
        new Badge("farmer","첫 수확 바구니",Activity.FARM,64,false),
        new Badge("farmer_master","풍성한 밭",Activity.FARM,512,false),
        new Badge("crop_collector","여섯 가지 수확",Activity.FARM,6,true),
        new Badge("hunter","야간 순찰",Activity.HUNT,25,false),
        new Badge("hunter_master","노련한 사냥꾼",Activity.HUNT,250,false),
        new Badge("bestiary","몬스터 연구가",Activity.HUNT,8,true),
        new Badge("traveler","산책의 시작",Activity.EXPLORE,5,true),
        new Badge("explorer","낯선 풍경",Activity.EXPLORE,12,true),
        new Badge("taster","새로운 한 입",Activity.FOOD,6,true),
        new Badge("gourmet","골고루 먹는 모험가",Activity.FOOD,12,true),
        new Badge("advancer","작은 성취",Activity.ADVANCEMENT,10,true),
        new Badge("achiever","차곡차곡",Activity.ADVANCEMENT,30,true));
    private static final List<Activity> ROTATION = List.of(Activity.FISH,Activity.FARM,Activity.HUNT,Activity.EXPLORE,Activity.FOOD);
    static List<Goal> goals(LocalDate day, boolean weekly) {
        LocalDate base = weekly ? week(day) : day;
        List<Activity> pool = new ArrayList<>(ROTATION);
        Collections.shuffle(pool, new Random(base.toEpochDay() ^ (weekly ? 0x529A31L : 0x1A80B4L)));
        return pool.subList(0,3).stream().map(a -> new Goal(a, switch(a) {
            case FISH -> weekly ? 40 : 6;
            case FARM -> weekly ? 160 : 32;
            case HUNT -> weekly ? 50 : 10;
            case EXPLORE -> weekly ? 8 : 3;
            case FOOD -> weekly ? 8 : 3;
            default -> throw new IllegalStateException();
        })).toList();
    }
    static LocalDate week(LocalDate day) { return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }
    static boolean token(String value) { return value != null && value.matches("[a-z0-9_:/.-]{1,96}"); }
    record Update(List<Goal> daily, List<Goal> weekly, List<Badge> badges) {
        static Update empty() { return new Update(List.of(),List.of(),List.of()); }
    }
    record View(LocalDate day, LocalDate week, Map<Activity,Integer> totals, Map<Activity,Integer> daily,
                Map<Activity,Integer> weekly, Map<Activity,Set<String>> seen, Set<String> badges,
                Set<Activity> dailyDone, Set<Activity> weeklyDone, long marks, String favorite, boolean notifyPlayer) {}
    static final class Progress {
        private LocalDate day, week;
        private final EnumMap<Activity,Integer> totals = new EnumMap<>(Activity.class), daily = new EnumMap<>(Activity.class), weekly = new EnumMap<>(Activity.class);
        private final EnumMap<Activity,Set<String>> seen = new EnumMap<>(Activity.class), daySeen = new EnumMap<>(Activity.class), weekSeen = new EnumMap<>(Activity.class);
        private final Set<String> badges = new HashSet<>();
        private final Set<Activity> dailyDone = EnumSet.noneOf(Activity.class), weeklyDone = EnumSet.noneOf(Activity.class);
        private long marks;
        private String favorite = "";
        private boolean notifyPlayer = true;
        Progress(LocalDate today) { day=today; week=week(today); }
        synchronized boolean touch(LocalDate now) {
            if (now.isBefore(day)) return false; // Clock rollback never awards a second copy of a past day.
            if (now.isAfter(day)) { day=now; daily.clear(); daySeen.clear(); dailyDone.clear(); }
            LocalDate newWeek=week(now);
            if (newWeek.isAfter(week)) { week=newWeek; weekly.clear(); weekSeen.clear(); weeklyDone.clear(); }
            return true;
        }
        private static boolean add(EnumMap<Activity,Set<String>> map, Activity activity, String value) {
            Set<String> values=map.computeIfAbsent(activity,k->new HashSet<>());
            return values.size()<512 && values.add(value);
        }
        private static void increment(EnumMap<Activity,Integer> counts, Activity activity) {
            counts.put(activity, (int)Math.min(Integer.MAX_VALUE,(long)counts.getOrDefault(activity,0)+1));
        }
        synchronized Update observe(Activity activity, String value, LocalDate now) {
            if (activity==null || !token(value) || !touch(now)) return Update.empty();
            boolean newEver=add(seen,activity,value);
            if (activity==Activity.ADVANCEMENT && !newEver) return Update.empty();
            boolean unique=activity==Activity.EXPLORE || activity==Activity.FOOD;
            if (!unique || newEver) increment(totals,activity);
            if (!unique || add(daySeen,activity,value)) increment(daily,activity);
            if (!unique || add(weekSeen,activity,value)) increment(weekly,activity);
            List<Goal> d=new ArrayList<>(),w=new ArrayList<>(); List<Badge> unlocked=new ArrayList<>();
            for (Goal g:goals(day,false)) if (daily.getOrDefault(g.activity(),0)>=g.target() && dailyDone.add(g.activity())) { d.add(g); marks=Math.min(Long.MAX_VALUE-5,marks)+5; }
            for (Goal g:goals(day,true)) if (weekly.getOrDefault(g.activity(),0)>=g.target() && weeklyDone.add(g.activity())) { w.add(g); marks=Math.min(Long.MAX_VALUE-20,marks)+20; }
            for (Badge b:BADGES) {
                int valueNow=b.distinct()?seen.getOrDefault(b.activity(),Set.of()).size():totals.getOrDefault(b.activity(),0);
                if(valueNow>=b.target() && badges.add(b.id())) unlocked.add(b);
            }
            return new Update(List.copyOf(d),List.copyOf(w),List.copyOf(unlocked));
        }
        synchronized View view(LocalDate now) {
            touch(now); EnumMap<Activity,Set<String>> copy=new EnumMap<>(Activity.class);
            seen.forEach((k,v)->copy.put(k,Set.copyOf(v)));
            return new View(day,week,Map.copyOf(totals),Map.copyOf(daily),Map.copyOf(weekly),Map.copyOf(copy),Set.copyOf(badges),Set.copyOf(dailyDone),Set.copyOf(weeklyDone),marks,favorite,notifyPlayer);
        }
        synchronized void favorite(String id) {
            if(id.isEmpty() || badges.contains(id)) favorite=id;
        }
        synchronized void toggleNotifications() { notifyPlayer=!notifyPlayer; }
        synchronized boolean notifications() { return notifyPlayer; }
        synchronized Properties encode() {
            Properties p=new Properties(); p.setProperty("format","1");p.setProperty("day",day.toString());p.setProperty("week",week.toString());
            p.setProperty("marks",Long.toString(marks));p.setProperty("favorite",favorite);p.setProperty("notify",Boolean.toString(notifyPlayer));
            p.setProperty("badges",String.join(",",new TreeSet<>(badges)));
            p.setProperty("dailyDone",dailyDone.stream().map(Enum::name).sorted().reduce((a,b)->a+","+b).orElse(""));
            p.setProperty("weeklyDone",weeklyDone.stream().map(Enum::name).sorted().reduce((a,b)->a+","+b).orElse(""));
            for(Activity a:Activity.values()) {
                p.setProperty("total."+a,totals.getOrDefault(a,0).toString()); p.setProperty("daily."+a,daily.getOrDefault(a,0).toString());p.setProperty("weekly."+a,weekly.getOrDefault(a,0).toString());
                p.setProperty("seen."+a,String.join(",",new TreeSet<>(seen.getOrDefault(a,Set.of()))));
                p.setProperty("daySeen."+a,String.join(",",new TreeSet<>(daySeen.getOrDefault(a,Set.of()))));
                p.setProperty("weekSeen."+a,String.join(",",new TreeSet<>(weekSeen.getOrDefault(a,Set.of()))));
            }
            return p;
        }
        static Progress decode(Properties p) {
            if(!"1".equals(p.getProperty("format")))throw new IllegalArgumentException("Unsupported progress format");
            Progress result=new Progress(LocalDate.parse(p.getProperty("day")));
            result.week=LocalDate.parse(p.getProperty("week"));
            if(!result.week.equals(week(result.day)))throw new IllegalArgumentException("Invalid week");
            result.marks=Long.parseLong(p.getProperty("marks"));if(result.marks<0)throw new IllegalArgumentException("Negative marks");
            result.notifyPlayer=Boolean.parseBoolean(p.getProperty("notify","true"));
            Set<String> known=new HashSet<>();BADGES.forEach(b->known.add(b.id()));
            for(String id:split(p.getProperty("badges",""))) {if(!known.contains(id))throw new IllegalArgumentException("Unknown badge");result.badges.add(id);}
            for(String id:split(p.getProperty("dailyDone","")))result.dailyDone.add(Activity.valueOf(id));
            for(String id:split(p.getProperty("weeklyDone","")))result.weeklyDone.add(Activity.valueOf(id));
            result.favorite=p.getProperty("favorite","");if(!result.favorite.isEmpty()&&!result.badges.contains(result.favorite))throw new IllegalArgumentException("Unowned favorite");
            for(Activity a:Activity.values()) {
                for(var pair:List.of(Map.entry("total.",result.totals),Map.entry("daily.",result.daily),Map.entry("weekly.",result.weekly))) {
                    int count=Integer.parseInt(p.getProperty(pair.getKey()+a,"0"));if(count<0)throw new IllegalArgumentException("Negative count");pair.getValue().put(a,count);
                }
                for(var pair:List.of(Map.entry("seen.",result.seen),Map.entry("daySeen.",result.daySeen),Map.entry("weekSeen.",result.weekSeen))) {
                    Set<String> values=new HashSet<>(split(p.getProperty(pair.getKey()+a,"")));
                    if(values.size()>512 || values.stream().anyMatch(v->!token(v)))throw new IllegalArgumentException("Invalid collection");
                    pair.getValue().put(a,values);
                }
            }
            return result;
        }
        private static List<String> split(String text) { return text.isEmpty()?List.of():Arrays.asList(text.split(",",-1)); }
    }
}
