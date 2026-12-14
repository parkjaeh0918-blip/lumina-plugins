package local.lumina.minigames;

/** 1.1.2 (2026-11-01): what the seeker may be told. A hider or disguise block is only sent once a straight line from the
 *  seeker's eye (or a spot one step away, so corners do not pop in late) reaches it; a wall hack then has nothing to draw. */
final class Sight {
 interface Solid {boolean at(int x,int y,int z);}
 static final double STEP=.25,MAX=96;
 static final long LINGER_NANOS=500_000_000L;
 private static final double[][] EYES={{0,0,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}};
 private static final double[][] BODY={{0,.1,0},{0,.9,0},{0,1.7,0},{.3,.9,.3},{-.3,.9,-.3},{.3,.9,-.3},{-.3,.9,.3}};
 private static final double[][] CUBE={{.5,.5,.5},{.05,.95,.05},{.95,.95,.05},{.05,.95,.95},{.95,.95,.95},{.5,.95,.5}};
 private Sight() {}

 static boolean clear(Solid s,double ax,double ay,double az,double bx,double by,double bz){
  double dx=bx-ax,dy=by-ay,dz=bz-az,length=Math.sqrt(dx*dx+dy*dy+dz*dz);if(length>MAX)return false;
  int steps=(int)Math.ceil(length/STEP);int endX=floor(bx),endY=floor(by),endZ=floor(bz);
  for(int i=1;i<steps;i++){double t=(double)i/steps;int x=floor(ax+dx*t),y=floor(ay+dy*t),z=floor(az+dz*t);if(x==endX&&y==endY&&z==endZ)return true;if(s.at(x,y,z))return false;}
  return true;}

 /** @param block true: (x,y,z) is a block corner; false: a player's feet. */
 static boolean sees(Solid s,double ex,double ey,double ez,double x,double y,double z,boolean block){
  double[][] targets=block?CUBE:BODY;
  for(double[] e:EYES){double fx=ex+e[0],fy=ey+e[1],fz=ez+e[2];if(e[0]!=0||e[2]!=0)if(s.at(floor(fx),floor(fy),floor(fz))||!clear(s,ex,ey,ez,fx,fy,fz))continue;
   for(double[] t:targets)if(clear(s,fx,fy,fz,x+t[0],y+t[1],z+t[2]))return true;}
  return false;}

 private static int floor(double v){return (int)Math.floor(v);}
}
