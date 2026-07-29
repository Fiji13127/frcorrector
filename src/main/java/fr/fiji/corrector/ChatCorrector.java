package fr.fiji.corrector;

import fr.fiji.corrector.engine.RuleEngine;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Etat du correcteur pendant qu'on tape dans le chat.
 *
 * L'analyse tourne dans un thread a part : le thread de rendu ne fait que
 * lire un champ volatile, donc zero micro-freeze quand on tape vite.
 */
public final class ChatCorrector {

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "frcorrector-analyse");
        t.setDaemon(true);
        return t;
    });

    private static volatile RuleEngine.Result pending;
    private static volatile String annule;       // texte d'avant, pour le Ctrl+Z

    private static String dernierTexte = "";
    private static long dernierChangement;
    private static boolean analyseDemandee;

    /** Appele a chaque frame depuis l'ecran de chat. */
    public static void tick(String texte) {
        if (!Config.actif) {
            pending = null;
            return;
        }
        if (!texte.equals(dernierTexte)) {
            dernierTexte = texte;
            dernierChangement = System.currentTimeMillis();
            analyseDemandee = false;
            pending = null;   // le texte a bouge : l'ancienne suggestion n'est plus valable
            annule = null;
        }
        if (!Config.auto || analyseDemandee) return;
        if (System.currentTimeMillis() - dernierChangement < Config.delaiMs) return;
        lancer(texte);
    }

    /** Analyse immediate (touche Ctrl+Espace en mode manuel). */
    public static void forcer(String texte) {
        dernierTexte = texte;
        analyseDemandee = false;
        lancer(texte);
    }

    private static void lancer(String texte) {
        analyseDemandee = true;
        if (texte.trim().length() < Config.longueurMini) {
            pending = null;
            return;
        }
        final String snapshot = texte;
        POOL.submit(() -> {
            try {
                RuleEngine.Result r = RuleEngine.analyse(snapshot, Config.majuscule);
                // Le joueur a peut-etre continue a taper entre-temps.
                if (snapshot.equals(dernierTexte) && r.hasChanges()) {
                    pending = r;
                } else if (snapshot.equals(dernierTexte)) {
                    pending = null;
                }
            } catch (Throwable t) {
                pending = null;
            }
        });
    }

    public static RuleEngine.Result get() {
        return pending;
    }

    /** Applique la correction et renvoie le nouveau texte (null si rien a faire). */
    public static String appliquer() {
        RuleEngine.Result r = pending;
        if (r == null) return null;
        annule = r.original;
        pending = null;
        dernierTexte = r.corrected;
        analyseDemandee = true;
        return r.corrected;
    }

    /** Ctrl+Z : renvoie le texte d'avant correction (null si rien). */
    public static String annuler() {
        String a = annule;
        annule = null;
        if (a != null) {
            dernierTexte = a;
            analyseDemandee = true;
            pending = null;
        }
        return a;
    }

    /** Echap : on ferme la suggestion et on ne la repropose pas pour ce texte. */
    public static void rejeter(String texte) {
        pending = null;
        annule = null;
        dernierTexte = texte;
        analyseDemandee = true;
    }

    public static void reset() {
        pending = null;
        annule = null;
        dernierTexte = "";
        analyseDemandee = false;
    }

    private ChatCorrector() {}
}
