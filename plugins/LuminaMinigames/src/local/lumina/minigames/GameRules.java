package local.lumina.minigames;
import java.util.*;
/** Pure rules shared by setup validation and real matches. No economy rewards. */
public final class GameRules {
 public enum Game { SAND("용암 스플리프"),RACE("장애물 달리기"),HIDE("블록 숨바꼭질"),ANVIL("모루 피하기");
  public final String label;Game(String label){this.label=label;}
  public static Game parse(String value){return switch(value.toLowerCase(Locale.ROOT)){case "용암","모래"->SAND;case "달리기"->RACE;case "숨바꼭질"->HIDE;case "모루"->ANVIL;default->valueOf(value.toUpperCase(Locale.ROOT));};}
 }
 public enum Phase { WAITING,COUNTDOWN,STARTING,PREVIEW,HIDING,PLAYING,RESETTING,ERROR }
 public record Box(int x1,int y1,int z1,int x2,int y2,int z2){
  public Box {if(x1>x2||y1>y2||z1>z2)throw new IllegalArgumentException("잘못된 범위");}
  public static Box between(int x,int y,int z,int a,int b,int c){return new Box(Math.min(x,a),Math.min(y,b),Math.min(z,c),Math.max(x,a),Math.max(y,b),Math.max(z,c));}
  public long volume(){return ((long)x2-x1+1)*((long)y2-y1+1)*((long)z2-z1+1);}
  public boolean contains(double x,double y,double z){return x>=x1&&x<x2+1.0&&y>=y1&&y<y2+1.0&&z>=z1&&z<z2+1.0;}
  public boolean overlaps(Box b){return x1<=b.x2&&x2>=b.x1&&y1<=b.y2&&y2>=b.y1&&z1<=b.z2&&z2>=b.z1;}
  public boolean encloses(Box b){return contains(b.x1,b.y1,b.z1)&&contains(b.x2,b.y2,b.z2);}
 }
 public static final Set<String> DISGUISES=Set.of("STONE","COBBLESTONE","OAK_PLANKS","SPRUCE_PLANKS","BRICKS","BOOKSHELF","HAY_BLOCK","MOSS_BLOCK");
 public static Box waitingRoom(int x,int y,int z,int minHeight,int maxHeight){
  if(x < -2046 || x > 2046 || z < -2046 || z > 2046 || y < minHeight || y > maxHeight-3)throw new IllegalArgumentException("참가 방 전체가 ±2048 및 월드 높이 안에 있어야 합니다");
  return new Box(x-2,y,z-2,x+2,y+2,z+2);
 }
 public static boolean finishes(int visited,int total){return visited==total;}
 // 1.1.1: more anvils sooner, shorter warnings, anvils thrown down, one aimed at a player each wave.
 public static double fallSpeed(int wave){return Math.min(1.6,0.5+Math.max(0,wave)*.03);}
 public static int hazardCount(int wave,int live){return Math.min(10,2+Math.max(0,wave)/5+Math.max(0,live-3)/3);}
 public static long warnMillis(int wave){return Math.max(450,800-Math.max(0,wave)*12L);}
 public static final int MAX_HAZARDS=36;
 public static List<Integer> targets(Random random,int amount,Set<Integer> busy){
  List<Integer> pool=new ArrayList<>();for(int i=0;i<100;i++)if(!busy.contains(i))pool.add(i);
  Collections.shuffle(pool,random);return List.copyOf(pool.subList(0,Math.min(Math.max(0,amount),Math.max(0,pool.size()-1))));
 }
}
