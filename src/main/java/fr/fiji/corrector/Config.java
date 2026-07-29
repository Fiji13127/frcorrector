package fr.fiji.corrector;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Config toute simple, lisible/editable a la main dans config/frcorrector/config.properties */
public final class Config {

    public static boolean actif = true;
    /** Analyse automatique apres la frappe (false = seulement sur la touche). */
    public static boolean auto = true;
    /** Delai d'inactivite avant analyse, en millisecondes. */
    public static int delaiMs = 350;
    /** Mettre une majuscule au premier mot. */
    public static boolean majuscule = true;
    /** Ne rien proposer en dessous de ce nombre de caracteres. */
    public static int longueurMini = 6;

    private static Path file;

    public static void load(Path configDir) {
        file = configDir.resolve("config.properties");
        Properties p = new Properties();
        try {
            if (Files.exists(file)) {
                try (InputStream in = Files.newInputStream(file)) {
                    p.load(in);
                }
                actif = bool(p, "actif", actif);
                auto = bool(p, "auto", auto);
                delaiMs = integer(p, "delaiMs", delaiMs);
                majuscule = bool(p, "majuscule", majuscule);
                longueurMini = integer(p, "longueurMini", longueurMini);
            }
        } catch (Exception ignored) {
        }
        save();
    }

    public static void save() {
        if (file == null) return;
        Properties p = new Properties();
        p.setProperty("actif", String.valueOf(actif));
        p.setProperty("auto", String.valueOf(auto));
        p.setProperty("delaiMs", String.valueOf(delaiMs));
        p.setProperty("majuscule", String.valueOf(majuscule));
        p.setProperty("longueurMini", String.valueOf(longueurMini));
        try {
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(file)) {
                p.store(out, "Correcteur FR - config");
            }
        } catch (Exception ignored) {
        }
    }

    private static boolean bool(Properties p, String k, boolean def) {
        String v = p.getProperty(k);
        return v == null ? def : Boolean.parseBoolean(v.trim());
    }

    private static int integer(Properties p, String k, int def) {
        try {
            String v = p.getProperty(k);
            return v == null ? def : Integer.parseInt(v.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private Config() {}
}
