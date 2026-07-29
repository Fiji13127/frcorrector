package fr.fiji.corrector;

import fr.fiji.corrector.engine.Lexicon;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

public class CorrectorMod implements ClientModInitializer {

    public static final String ID = "frcorrector";
    public static final Logger LOG = LoggerFactory.getLogger(ID);

    private static KeyBinding toggle;

    @Override
    public void onInitializeClient() {
        Path dir = FabricLoader.getInstance().getConfigDir().resolve(ID);
        Config.load(dir);

        // Chargement des dictionnaires hors du thread principal : le jeu ne bloque pas.
        Thread t = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            Lexicon.load(dir);
            LOG.info("[Correcteur FR] {} regles, {} verbes, {} mots du dictionnaire, charges en {} ms",
                    Lexicon.MOTS.size(), Lexicon.VERBES_ER.size(),
                    fr.fiji.corrector.engine.Speller.taille(),
                    System.currentTimeMillis() - t0);
        }, "frcorrector-chargement");
        t.setDaemon(true);
        t.start();

        toggle = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.frcorrector.toggle",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_F6,
                "category.frcorrector"));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggle.wasPressed()) {
                Config.actif = !Config.actif;
                Config.save();
                ChatCorrector.reset();
                if (client.player != null) {
                    client.player.sendMessage(Text.literal(
                                    "[Correcteur FR] " + (Config.actif ? "active" : "desactive"))
                            .formatted(Config.actif ? Formatting.GREEN : Formatting.RED), true);
                }
            }
        });
    }
}
