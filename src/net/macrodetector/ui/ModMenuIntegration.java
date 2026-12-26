package net.macrodetector.ui;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.macrodetector.MacroDetectorMod;

/**
 * Soft Mod Menu entrypoint: exposes Macro Detector's native settings screen
 * via the Configure button in Mod Menu.
 */
public final class ModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return parent -> new DetectorConfigScreen(parent, MacroDetectorMod.getEngine());
    }
}
