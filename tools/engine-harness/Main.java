package harness;

import java.io.File;

import ru.ytkab0bp.slicebeam.engine.EngineQueue;
import ru.ytkab0bp.slicebeam.engine.HttpApi;
import ru.ytkab0bp.slicebeam.engine.SliceJob;

/** Starts the real {@link HttpApi} on a desktop JVM with {@link FakeEngine} behind it. */
public final class Main {

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 18080;
        File webDir = new File(args.length > 1 ? args[1] : "app/src/main/assets/web");
        File work = new File(System.getProperty("java.io.tmpdir"), "orcam-engine-harness");
        String token = args.length > 2 ? args[2] : "testtoken1234567";

        EngineQueue queue = new EngineQueue();
        SliceJob job = new SliceJob();
        FakeEngine engine = new FakeEngine(work);
        HttpApi api = new HttpApi(port, engine, queue, job, webDir, new File(work, "uploads"), token);
        System.out.println("listening on " + port + " web=" + webDir.getAbsolutePath()
                + " token=" + token + " pid=" + ProcessHandle.current().pid());
        System.out.flush();
        Thread.sleep(30 * 60 * 1000L);
    }
}
