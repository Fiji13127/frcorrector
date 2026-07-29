package fr.fiji.corrector.mixin;

import fr.fiji.corrector.ChatCorrector;
import fr.fiji.corrector.Config;
import fr.fiji.corrector.engine.RuleEngine;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChatScreen.class)
public class ChatScreenMixin {

    @Shadow
    protected TextFieldWidget chatField;

    private static final int FOND = 0xD8101014;
    private static final int BORDURE = 0xFF3B7A57;
    private static final int TEXTE = 0xFFDDDDDD;
    private static final int SURLIGNE = 0xFF55FF77;
    private static final int GRIS = 0xFF7A7A7A;

    // ------------------------------------------------------------------
    //  Nettoyage a l'ouverture / fermeture du chat
    // ------------------------------------------------------------------

    @Inject(method = "init", at = @At("TAIL"), require = 0)
    private void frcorrector$init(CallbackInfo ci) {
        ChatCorrector.reset();
    }

    @Inject(method = "removed", at = @At("TAIL"), require = 0)
    private void frcorrector$removed(CallbackInfo ci) {
        ChatCorrector.reset();
    }

    // ------------------------------------------------------------------
    //  Affichage de la popup
    // ------------------------------------------------------------------

    @Inject(method = "render", at = @At("TAIL"))
    private void frcorrector$render(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (this.chatField == null) return;

        ChatCorrector.tick(this.chatField.getText());

        RuleEngine.Result r = ChatCorrector.get();
        if (r == null) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        TextRenderer tr = mc.textRenderer;
        int largeurEcran = mc.getWindow().getScaledWidth();
        int hauteurEcran = mc.getWindow().getScaledHeight();

        String indice = "  [Tab]";
        int dispo = largeurEcran - 12 - tr.getWidth(indice);
        String texte = r.corrected;
        boolean tronque = tr.getWidth(texte) > dispo;
        if (tronque) {
            texte = tr.trimToWidth(texte, dispo - tr.getWidth("...")) + "...";
        }

        int y = hauteurEcran - 27;
        int largeur = Math.min(largeurEcran - 4, tr.getWidth(texte) + tr.getWidth(indice) + 8);

        ctx.fill(2, y - 3, 2 + largeur, y + 11, FOND);
        ctx.fill(2, y - 3, 3, y + 11, BORDURE);

        int x = 6;
        if (tronque) {
            // texte coupe : plus de correspondance fiable avec les intervalles
            ctx.drawTextWithShadow(tr, texte, x, y, TEXTE);
            x += tr.getWidth(texte);
        } else {
            int curseur = 0;
            for (int[] range : r.changes) {
                if (range[0] > curseur) {
                    String avant = texte.substring(curseur, range[0]);
                    ctx.drawTextWithShadow(tr, avant, x, y, TEXTE);
                    x += tr.getWidth(avant);
                }
                String corrige = texte.substring(range[0], range[1]);
                ctx.drawTextWithShadow(tr, corrige, x, y, SURLIGNE);
                x += tr.getWidth(corrige);
                curseur = range[1];
            }
            if (curseur < texte.length()) {
                String fin = texte.substring(curseur);
                ctx.drawTextWithShadow(tr, fin, x, y, TEXTE);
                x += tr.getWidth(fin);
            }
        }
        ctx.drawTextWithShadow(tr, indice, x, y, GRIS);
    }

    // ------------------------------------------------------------------
    //  Raccourcis clavier
    // ------------------------------------------------------------------

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void frcorrector$keyPressed(int key, int scan, int mods, CallbackInfoReturnable<Boolean> cir) {
        if (!Config.actif || this.chatField == null) return;

        // Tab : appliquer la correction proposee.
        // On intercepte AVANT ChatInputSuggestor, sinon il avale la touche.
        if (key == GLFW.GLFW_KEY_TAB && ChatCorrector.get() != null) {
            String nouveau = ChatCorrector.appliquer();
            if (nouveau != null) {
                this.chatField.setText(nouveau);
                cir.setReturnValue(true);
            }
            return;
        }

        // Ctrl+Espace : forcer une analyse tout de suite.
        if (key == GLFW.GLFW_KEY_SPACE && Screen.hasControlDown()) {
            ChatCorrector.forcer(this.chatField.getText());
            cir.setReturnValue(true);
            return;
        }

        // Ctrl+Z : revenir au texte d'avant correction.
        if (key == GLFW.GLFW_KEY_Z && Screen.hasControlDown()) {
            String avant = ChatCorrector.annuler();
            if (avant != null) {
                this.chatField.setText(avant);
                cir.setReturnValue(true);
            }
            return;
        }

        // Echap avec une suggestion affichee : on ferme juste la suggestion.
        if (key == GLFW.GLFW_KEY_ESCAPE && ChatCorrector.get() != null) {
            ChatCorrector.rejeter(this.chatField.getText());
            cir.setReturnValue(true);
        }
    }
}
