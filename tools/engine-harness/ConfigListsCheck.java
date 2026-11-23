package harness;

import ru.ytkab0bp.slicebeam.engine.ConfigLists;

/** The generated per-profile option lists (what the web settings tabs are filtered by). */
public final class ConfigListsCheck {
    static int failures;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + name);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        check("impresión incluye layer_height", ConfigLists.contains("print", "layer_height"));
        check("impresión incluye outer_wall_speed", ConfigLists.contains("print", "outer_wall_speed"));
        check("impresión no incluye nozzle_temperature", !ConfigLists.contains("print", "nozzle_temperature"));
        check("filamento incluye nozzle_temperature", ConfigLists.contains("filament", "nozzle_temperature"));
        check("filamento no incluye layer_height", !ConfigLists.contains("filament", "layer_height"));
        check("impresora incluye nozzle_diameter", ConfigLists.contains("printer", "nozzle_diameter"));
        check("impresora incluye retraction_length", ConfigLists.contains("printer", "retraction_length"));
        check("impresora incluye machine_max_speed_x", ConfigLists.contains("printer", "machine_max_speed_x"));
        check("impresora no incluye layer_height", !ConfigLists.contains("printer", "layer_height"));
        check("lista desconocida: nada", !ConfigLists.contains("otra", "layer_height"));
        System.out.println(failures == 0 ? "LISTS_OK" : "LISTS_FAIL " + failures);
        System.exit(failures == 0 ? 0 : 1);
    }
}
