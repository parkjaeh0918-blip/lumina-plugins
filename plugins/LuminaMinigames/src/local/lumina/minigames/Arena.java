package local.lumina.minigames;
import java.util.*;import org.bukkit.*;import org.bukkit.configuration.ConfigurationSection;
import static local.lumina.minigames.GameRules.*;
final class Arena {
 final Game game;final World world;boolean enabled;Phase phase=Phase.WAITING;
 final Map<String,Box> regions=new LinkedHashMap<>();final Map<String,Location> points=new LinkedHashMap<>();
 final LinkedHashMap<UUID,Member> members=new LinkedHashMap<>();final Set<UUID> queue=new LinkedHashSet<>();
 final Map<String,String> template=new LinkedHashMap<>();final List<org.bukkit.entity.Entity> entities=new ArrayList<>();
 final Map<Integer,Long> warnings=new HashMap<>();final Map<Integer,org.bukkit.entity.FallingBlock> anvils=new HashMap<>();
 final Map<Integer,Double> anvilY=new HashMap<>();
 long deadline,countdown;UUID round,seeker;int wave,min=2;boolean dirty;
 static final class Member {final UUID id;boolean alive=true,finished;int checkpoint,hits;long finish;Location checkpointAt,anchor;org.bukkit.entity.FallingBlock disguise;/* 1.1.0: client-only block disguise */Location blockAt,crouchAt;org.bukkit.block.data.BlockData look;long crouchSince,seen;boolean blockShown;Member(UUID id){this.id=id;}}
 Arena(Game game,World world){this.game=game;this.world=world;}
 static Box box(ConfigurationSection c){return c==null?null:new Box(c.getInt("x1"),c.getInt("y1"),c.getInt("z1"),c.getInt("x2"),c.getInt("y2"),c.getInt("z2"));}
 static void saveBox(ConfigurationSection c,Box b){c.set("x1",b.x1());c.set("y1",b.y1());c.set("z1",b.z1());c.set("x2",b.x2());c.set("y2",b.y2());c.set("z2",b.z2());}
 boolean in(String region,Location l){Box b=regions.get(region);return b!=null&&l.getWorld()==world&&b.contains(l.getX(),l.getY(),l.getZ());}
 long alive(){return members.values().stream().filter(m->m.alive&&!m.finished).count();}
 String key(){return game.name().toLowerCase(Locale.ROOT);}
 List<String> missing(Location lobby){
  List<String> errors=new ArrayList<>();if(lobby==null)errors.add("공용 로비");
  for(String s:List.of("arena","queue"))if(!regions.containsKey(s))errors.add("범위 "+s);
  for(String s:List.of("wait","spawn","spectator"))if(!points.containsKey(s))errors.add("위치 "+s);
  Box area=regions.get("arena"),queueBox=regions.get("queue");
  if(area!=null){if(area.volume()>262144||area.x2()-area.x1()>63||area.z2()-area.z1()>63)errors.add("경기장 최대 64×64 / 부피 262144");if(queueBox!=null&&queueBox.overlaps(area))errors.add("참가 구역과 경기장 겹침");
   if(points.containsKey("spawn")&&!in("arena",points.get("spawn")))errors.add("spawn이 경기장 밖");if(points.containsKey("spectator")&&in("arena",points.get("spectator")))errors.add("관전석을 경기장 밖에 배치");}
  if(points.containsKey("wait")&&!in("queue",points.get("wait")))errors.add("wait가 참가 구역 밖");
  if(game==Game.SAND||game==Game.ANVIL){Box f=regions.get("floor");if(f==null)errors.add("복구 바닥 범위 floor");else{if(f.y1()!=f.y2()||f.volume()>4096)errors.add("floor는 한 층·4096칸 이하");if(area!=null&&!area.encloses(f))errors.add("floor가 경기장 밖");if(game==Game.ANVIL&&(f.x2()-f.x1()!=9||f.z2()-f.z1()!=9))errors.add("모루 floor는 정확히 10×10");}if(template.isEmpty())errors.add("바닥 원본 저장 save");}
  if(game==Game.RACE&&!regions.containsKey("finish"))errors.add("결승 범위 finish");
  if(game==Game.HIDE&&!points.containsKey("seeker"))errors.add("술래 출발점 seeker");
  return errors;
 }
}
