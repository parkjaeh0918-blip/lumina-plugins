package local.lumina.minigames;
import java.nio.file.*;import java.nio.channels.FileChannel;import java.nio.charset.StandardCharsets;import java.util.concurrent.*;
/** Acknowledged checkpoints precede mutation; one ordered worker writes atomic files. */
final class MiniStore implements AutoCloseable {
 private final ExecutorService io=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(64),r->{Thread t=new Thread(r,"minigame-store");t.setDaemon(true);return t;});
 CompletableFuture<Void> write(Path path,String value){CompletableFuture<Void> f=new CompletableFuture<>();try{io.execute(()->{try{atomic(path,value);f.complete(null);}catch(Exception e){f.completeExceptionally(e);}});}catch(RejectedExecutionException e){f.completeExceptionally(e);}return f;}
 static void atomic(Path path,String value)throws Exception{
  Files.createDirectories(path.getParent());Path temp=Files.createTempFile(path.getParent(),path.getFileName()+"-",".tmp");
  try{Files.writeString(temp,value,StandardCharsets.UTF_8);try(FileChannel c=FileChannel.open(temp,StandardOpenOption.WRITE)){c.force(true);}Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}finally{Files.deleteIfExists(temp);}
 }
 public void close(){io.shutdown();try{io.awaitTermination(20,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}}
}
