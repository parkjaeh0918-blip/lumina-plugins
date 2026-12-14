package local.lumina.weather;
import org.bukkit.*;
import org.bukkit.event.*;
import org.bukkit.event.weather.*;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Clear-weather policy, independent of the clock and NPC/economy plugins. */
public final class LuminaWeather extends JavaPlugin implements Listener {
    @Override public void onEnable(){
        Bukkit.getPluginManager().registerEvents(this,this);
        Bukkit.getGlobalRegionScheduler().runDelayed(this,task->{
            for(World world:Bukkit.getWorlds())apply(world);
            getLogger().info("Clear-weather policy active for overworlds; daylight rules unchanged");
            for(World world:Bukkit.getWorlds())if(normal(world))getLogger().info("Weather verified: world="+world.getName()+" rain="+world.hasStorm()+" thunder="+world.isThundering()+" weatherCycle="+world.getGameRuleValue(GameRule.DO_WEATHER_CYCLE));
        },1);
        // Repair changes made directly by commands or other plugins without weather events.
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(this,task->{for(World world:Bukkit.getWorlds())apply(world);},200,200);
    }
    private static boolean normal(World world){return world.getEnvironment()==World.Environment.NORMAL;}
    private void apply(World world){
        if(!normal(world))return;
        if(!Boolean.FALSE.equals(world.getGameRuleValue(GameRule.DO_WEATHER_CYCLE)))world.setGameRule(GameRule.DO_WEATHER_CYCLE,false);
        if(world.hasStorm())world.setStorm(false);
        if(world.isThundering())world.setThundering(false);
        if(world.getClearWeatherDuration()<12000)world.setClearWeatherDuration(Integer.MAX_VALUE);
    }
    @EventHandler public void loaded(WorldLoadEvent e){Bukkit.getGlobalRegionScheduler().execute(this,()->apply(e.getWorld()));}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void rain(WeatherChangeEvent e){if(normal(e.getWorld())&&e.toWeatherState())e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void thunder(ThunderChangeEvent e){if(normal(e.getWorld())&&e.toThunderState())e.setCancelled(true);}
}
