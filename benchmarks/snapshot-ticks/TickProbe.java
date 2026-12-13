import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

public final class TickProbe extends JavaPlugin {
    private final List<Long> samples = new ArrayList<Long>();
    private long previous;
    private long stopAfterSamples;
    @Override public void onEnable() {
        stopAfterSamples = Long.getLong("guilds.tickProbe.stopAfterSamples", 0L);
        previous = System.nanoTime();
        getServer().getScheduler().runTaskTimer(this, () -> {
            long now = System.nanoTime();
            samples.add((now - previous) / 1000000L);
            previous = now;
            if (stopAfterSamples > 0 && samples.size() >= stopAfterSamples) Bukkit.shutdown();
        }, 1L, 1L);
    }
    @Override public void onDisable() {
        try (FileWriter out = new FileWriter(new File(getDataFolder(), "ticks-ms.csv"))) {
            for (Long sample : samples) out.write(sample + "\n");
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
