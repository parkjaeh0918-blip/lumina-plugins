package local.lumina.leisure;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Per-account progress only. No valuable reward transactions; at most ten seconds lost on a crash. */
final class LeisureStore implements AutoCloseable {
    private final Path root;
    private final Consumer<String> warning;
    private final ConcurrentMap<UUID,LeisureModel.Progress> players=new ConcurrentHashMap<>();
    private final Set<UUID> broken=ConcurrentHashMap.newKeySet(),dirty=ConcurrentHashMap.newKeySet();
    private final ScheduledThreadPoolExecutor worker=new ScheduledThreadPoolExecutor(1,r->{Thread t=new Thread(r,"lumina-leisure-save");t.setDaemon(true);return t;});
    LeisureStore(Path root,Consumer<String> warning) throws IOException {
        this.root=root;this.warning=warning;Files.createDirectories(root);
        try(var files=Files.list(root)) {
            for(Path path:files.filter(p->p.getFileName().toString().endsWith(".properties")).toList()) {
                UUID id;
                try{id=UUID.fromString(path.getFileName().toString().replace(".properties",""));}catch(IllegalArgumentException ex){continue;}
                try {
                    if(Files.size(path)>256*1024)throw new IOException("Oversize progress");
                    Properties data=new Properties();try(InputStream input=Files.newInputStream(path)){data.load(input);}
                    players.put(id,LeisureModel.Progress.decode(data));
                }catch(Exception ex){broken.add(id);warning.accept("Leisure progress refused for "+id+": "+ex.getClass().getSimpleName()+"; original preserved");}
            }
        }
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);worker.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
        worker.scheduleWithFixedDelay(this::flush,10,10,TimeUnit.SECONDS);
    }
    LeisureModel.Progress get(UUID id,LocalDate day) {return broken.contains(id)?null:players.computeIfAbsent(id,k->new LeisureModel.Progress(day));}
    void changed(UUID id) {if(!broken.contains(id))dirty.add(id);}
    synchronized void flush() {
        for(UUID id:List.copyOf(dirty)) {
            if(!dirty.remove(id))continue;
            LeisureModel.Progress progress=players.get(id);if(progress==null)continue;
            Path target=root.resolve(id+".properties"),temp=root.resolve(id+".properties.tmp");
            try {
                Properties copy=progress.encode();
                try(OutputStream output=Files.newOutputStream(temp,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING)){copy.store(output,"Lumina leisure progress v1 - no currency or items");}
                try(FileChannel channel=FileChannel.open(temp,StandardOpenOption.WRITE)){channel.force(true);}
                Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }catch(Exception ex){dirty.add(id);warning.accept("Leisure save pending for "+id+": "+ex.getClass().getSimpleName());}
        }
    }
    @Override public void close() {
        worker.shutdown();
        try {if(!worker.awaitTermination(5,TimeUnit.SECONDS)){warning.accept("Leisure save worker still draining; final flush waiting");}}catch(InterruptedException ex){Thread.currentThread().interrupt();}
        flush();
    }
}
