package ru.ytkab0bp.slicebeam.boot;

import java.io.File;
import java.io.IOException;

import ru.ytkab0bp.slicebeam.SliceBeam;
import ru.ytkab0bp.slicebeam.slic3r.Slic3rConfigWrapper;

@SuppressWarnings("ResultOfMethodCallIgnored")
public class LoadSlic3rConfigTask extends BootTask {
    public LoadSlic3rConfigTask() {
        super(() -> {
            File cfgFile = SliceBeam.getConfigFile();
            // slic3r_current.ini is the file the main process hands to the native engine mid-slice.
            // The ":engine" process shares the same files dir and must not delete it.
            if (!SliceBeam.ENGINE_PROCESS) {
                SliceBeam.getCurrentConfigFile().delete();
            }
            if (cfgFile.exists()) {
                try {
                    SliceBeam.CONFIG = new Slic3rConfigWrapper(cfgFile);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
        });
        onWorker();
    }
}
