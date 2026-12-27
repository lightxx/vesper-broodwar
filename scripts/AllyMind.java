import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.Consumer;

/** Independent workers for chat and strategy. Never wait for a model on the simulation thread. */
final class AllyMind implements AutoCloseable, Consumer<String> {
    private record Turn(String line, long queued) {}
    private final ArrayBlockingQueue<Turn> pending = new ArrayBlockingQueue<>(4);
    private final Process worker;
    private final Thread pump;

    AllyMind(AllyRadio radio) throws IOException {
        this(radio.banter()==null ? "conversation" : "personality",radio::decision);
        radio.connect(this);
        radio.feedback(this);
    }

    AllyMind(AllyBanter banter) throws IOException {
        this("aside",banter::decision);
        banter.connect(this);
    }

    AllyMind(AllyAdvisor advisor) throws IOException {
        this("advisor",advisor::decision);
        advisor.connect(this);
    }

    private AllyMind(String role,Consumer<String> answer) throws IOException {
        var script = Path.of("../../scripts/vesper-chat.py").toAbsolutePath().normalize();
        var process=new ProcessBuilder("python3","-B",script.toString());
        if (!role.equals("conversation")) process.command().add("--"+role);
        worker=process.redirectError(ProcessBuilder.Redirect.INHERIT).start();
        pump=Thread.ofPlatform().daemon().name("vesper-"+role).start(() -> serve(role,answer));
    }

    @Override public void accept(String line) {
        pending.offer(new Turn(line,System.nanoTime()));
    }

    private void serve(String role,Consumer<String> receive) {
        try (var in=worker.inputReader(StandardCharsets.UTF_8);
             var out=worker.outputWriter(StandardCharsets.UTF_8)) {
            while (!Thread.currentThread().isInterrupted()) {
                var turn=pending.take();
                if (System.nanoTime()-turn.queued>12_000_000_000L) continue;
                String id=turn.line.substring(0,turn.line.indexOf('\t'));
                out.write(turn.line);
                out.newLine();
                out.flush();
                // Corrections are one-way. Waiting for a response here would block the next chat.
                if (turn.line.startsWith("0\tfeedback\t")) continue;
                String answer=in.readLine();
                if (answer==null) throw new EOFException();
                if (System.nanoTime()-turn.queued>25_000_000_000L) continue;
                if (answer.startsWith("decide "+id+" ")) receive.accept(answer);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (IOException stopped) {
            if (!Thread.currentThread().isInterrupted()) System.err.println("Vesper "+role+" offline. Gameplay continues.");
        } finally {
            worker.destroy();
        }
    }

    @Override public void close() {
        pump.interrupt();
        worker.destroy();
    }
}
