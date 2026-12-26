package net.macrodetector.ui;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.macrodetector.MacroDetectorMod;

public final class ModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return parent -> new DetectorConfigScreen(parent, MacroDetectorMod.getEngine());
    }
}
