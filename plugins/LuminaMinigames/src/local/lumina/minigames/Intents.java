package local.lumina.minigames;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 1.0.7 (2026-10-30): one-shot travel intents shared with the hub (MiniPortal) through files in the shared folder.
 * A pad on one server writes "<uuid>.intent" (target server + what to do on arrival) and then asks the proxy to move the player;
 * the target server reads and deletes it on join. Only whitelisted short words are written or accepted; nothing else is read.
 */
final class Intents {
 private Intents() {}
 static final Pattern WORD = Pattern.compile("[a-z]{1,16}(:[a-z]{1,16})?");

 static void write(Path dir, UUID id, String target, String intent) throws IOException {
  if (!WORD.matcher(target).matches() || !(intent.isEmpty() || WORD.matcher(intent).matches())) throw new IllegalArgumentException("intent");
  Files.createDirectories(dir);
  Path tmp = dir.resolve(id + ".tmp"), out = dir.resolve(id + ".intent");
  Files.writeString(tmp, "target=" + target + "\nintent=" + intent + "\nat=" + System.currentTimeMillis() + "\n", StandardCharsets.UTF_8);
  try { Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
  catch (AtomicMoveNotSupportedException e) { Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING); }
 }

 /** The arrival intent for this server ("" when the pad had none), or null. The file is deleted once read for this server or once stale. */
 static String take(Path dir, UUID id, String target, long maxAgeMs) {
  Path f = dir.resolve(id + ".intent");
  try {
   if (!Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)) return null;
   if (Files.size(f) > 512) { Files.deleteIfExists(f); return null; }
   String t = null, intent = null; long at = -1;
   for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
    int eq = line.indexOf('='); if (eq < 0) continue; String k = line.substring(0, eq), v = line.substring(eq + 1).trim();
    if (k.equals("target")) t = v; else if (k.equals("intent")) intent = v; else if (k.equals("at")) at = Long.parseLong(v);
   }
   long age = System.currentTimeMillis() - at;
   boolean valid = t != null && WORD.matcher(t).matches() && intent != null && (intent.isEmpty() || WORD.matcher(intent).matches()) && at > 0;
   if (valid && !t.equals(target)) { if (age > maxAgeMs * 4) Files.deleteIfExists(f); return null; }
   Files.deleteIfExists(f);
   return valid && age >= -5_000 && age <= maxAgeMs ? intent : null;
  } catch (IOException | RuntimeException e) { try { Files.deleteIfExists(f); } catch (IOException ignored) {} return null; }
 }
}
