package fr.fiji.corrector.engine;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class Lexicon {

    /** fautif -> correct (charge depuis mots.txt + le fichier de config du joueur) */
    public static final Map<String, String> MOTS = new HashMap<>();

    /** infinitifs en -er, sans accents (raler, manger, corriger...) */
    public static final Set<String> VERBES_ER = new HashSet<>();

    /** Mots que le correcteur ne doit JAMAIS toucher (pseudos, items...). */
    public static final Set<String> BLANC = new HashSet<>();

    // ------------------------------------------------------------------
    //  Ensembles grammaticaux utilises par les regles contextuelles
    // ------------------------------------------------------------------

    /** Sujets singuliers : "il a", "on a", "ça a"... */
    public static final Set<String> SUJET_SING = set(
            "il", "elle", "on", "ça", "ca", "c'", "qui", "celui", "celle",
            "quelqu'un", "chacun", "n'", "y", "ceci", "cela");

    /** Sujets qui peuvent porter le verbe "avoir" : "il a", "on a"... */
    public static final Set<String> SUJET_AVOIR = set(
            "il", "elle", "on", "ça", "ca", "qui", "celui", "celle",
            "chacun", "quelqu'un", "personne", "tout", "y");

    /** Sujets pluriels : "ils ont", "elles ont"... */
    public static final Set<String> SUJET_PLUR = set(
            "ils", "elles", "qui", "ceux", "celles", "gens", "joueurs",
            "admins", "serveurs", "tous", "toutes", "certains", "beaucoup",
            "plusieurs", "eux", "n'");

    /** Petits mots qui se collent devant un verbe : "ça se passe", "on n'a pas". */
    public static final Set<String> CLITIQUES = set(
            "ne", "n'", "se", "s'", "me", "m'", "te", "t'", "le", "la", "les",
            "lui", "leur", "y", "en", "l'");

    /** Formes conjuguees courantes (signal fort : le mot d'avant est un sujet). */
    public static final Set<String> VERBES_CONJ = set(
            "est", "était", "sera", "serait", "sont", "étaient",
            "a", "avait", "aura", "aurait", "ont", "avaient",
            "va", "allait", "ira", "vont",
            "fait", "faisait", "fera", "font",
            "dit", "disait", "peut", "pouvait", "pourra", "peuvent",
            "veut", "voulait", "voudra", "veulent",
            "doit", "devait", "devra", "doivent",
            "sait", "savait", "vient", "venait", "prend", "met", "mets",
            "sert", "servait", "marche", "marchait", "arrive", "arrivait",
            "dépend", "existe", "reste", "restait", "passe", "passait",
            "coûte", "semble", "paraît", "suffit", "change", "aide",
            "gêne", "plaît", "tourne", "tournait", "bug", "bugue", "lag",
            "lague", "crash", "crashe", "ressemble", "dure", "compte",
            "revient", "mérite", "rend", "donne", "risque", "commence",
            "finit", "cherche", "manque", "traîne", "casse", "avance",
            "devrait", "pourrait", "faudrait", "voudrait", "vaudrait",
            "vaut", "devient", "devenait", "permet", "permettait",
            "empêche", "oblige", "provoque", "bloque", "fonctionne",
            "fonctionnait", "marchera", "deviendra", "rendra", "donnera",
            "servira", "prendra", "changera", "aidera", "suffirait",
            "appartient", "concerne", "intéresse");

    /** Commandes de message prive : /msg PSEUDO texte. On saute le pseudo. */
    public static final Set<String> CMD_AVEC_CIBLE = set(
            "msg", "tell", "w", "whisper", "m", "t", "pm", "dm", "mp",
            "message", "envoyer", "mail", "tellme");

    /** Commandes ou le texte suit directement : /r texte, /me texte. */
    public static final Set<String> CMD_TEXTE = set(
            "r", "reply", "rep", "repondre", "me", "say", "s", "shout",
            "global", "g", "local", "l", "chat", "c", "ac", "hc",
            "party", "p", "guild", "gu", "faction", "f", "team", "tc",
            "staff", "helpop", "ticket", "annonce", "broadcast", "bc");

    /** Formes du verbe etre : ce qui suit est un participe, pas un infinitif. */
    public static final Set<String> ETRE = set(
            "est", "sont", "suis", "es", "sommes", "êtes", "était", "étais",
            "étaient", "sera", "seront", "serait", "seraient", "c'est",
            "s'est", "n'est", "était");

    /**
     * Noms qui suivent "avoir" sans determinant : "j'ai envie", "j'ai marre".
     * Sans cette liste, la regle du participe passe les transformerait en
     * "j'ai envié" ou "j'ai marré".
     */
    public static final Set<String> APRES_AVOIR = set(
            "envie", "marre", "faim", "soif", "peur", "raison", "tort",
            "besoin", "mal", "froid", "chaud", "honte", "confiance", "hâte",
            "sommeil", "chance", "cours", "lieu", "tendance", "conscience",
            "honneur", "plaisir", "horreur", "pitié", "courage", "patience",
            "affaire", "recours", "droit", "accès", "rendez-vous", "idée");

    /** Determinants qui trahissent le genre quand le nom est ambigu. */
    public static final Set<String> DET_FEM_SG = set(
            "la", "une", "ma", "ta", "sa", "cette", "toute", "quelle");
    public static final Set<String> DET_MAS_SG = set(
            "le", "un", "mon", "ton", "son", "ce", "cet", "tout", "quel");

    /** Determinants pluriels : le nom qui suit doit etre au pluriel. */
    public static final Set<String> DET_PLURIEL = set(
            "les", "des", "ces", "mes", "tes", "ses", "nos", "vos", "leurs",
            "plusieurs", "quelques", "certains", "certaines", "divers",
            // les nombres imposent aussi le pluriel : "deux minute" -> "minutes"
            "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf",
            "dix", "onze", "douze", "quinze", "vingt", "trente", "quarante",
            "cinquante", "cent", "mille");

    /** Noms courants apres lesquels "se" est forcement "ce". */
    public static final Set<String> NOMS_APRES_CE = set(
            "soir", "matin", "midi", "jour", "moment", "coup", "truc", "mec",
            "type", "genre", "mois", "an", "temps", "monde", "prix", "serveur",
            "plugin", "event", "week", "weekend", "point", "cas", "sujet",
            "probleme", "problème", "message", "joueur", "mode", "systeme",
            "système", "debat", "débat", "projet", "endroit");

    /** Conjugaison avec "je" : forme de la 3e personne -> forme correcte. */
    public static final java.util.Map<String, String> AVEC_JE = map(
            "peut", "peux", "veut", "veux", "doit", "dois", "va", "vais",
            "fait", "fais", "sait", "sais", "dit", "dis", "voit", "vois",
            "vient", "viens", "prend", "prends", "met", "mets",
            "sort", "sors", "part", "pars", "sent", "sens", "perd", "perds");

    /** Conjugaison avec "tu". */
    public static final java.util.Map<String, String> AVEC_TU = map(
            "peut", "peux", "veut", "veux", "doit", "dois", "va", "vas",
            "est", "es", "a", "as", "fait", "fais", "sait", "sais",
            "dit", "dis", "voit", "vois", "vient", "viens",
            "prend", "prends", "met", "mets", "rappel", "rappelles");

    /** Auxiliaires : ce qui suit est un PARTICIPE ("j'ai mangé"). */
    public static final Set<String> AUX = set(
            "ai", "as", "a", "avons", "avez", "ont", "avait", "avais",
            "avaient", "aura", "auras", "aurait", "auraient",
            "est", "sont", "suis", "es", "sommes", "êtes", "était",
            "étais", "étaient", "sera", "seront", "serait", "été",
            "s'est", "c'est", "m'a", "t'a", "l'a", "n'a", "n'ai",
            "s'était", "c'était", "m'était", "n'était", "s'étaient",
            "j'avais", "j'ai", "n'avait", "n'avais", "s'étais");

    /** Ce qui suit est un INFINITIF ("je vais manger", "à faire"). */
    public static final Set<String> DECLENCHE_INF = set(
            "de", "d'", "à", "a", "pour", "sans", "faut", "va", "vais",
            "vas", "allez", "allons", "vont", "peut", "peux", "pouvez",
            "doit", "dois", "devez", "veut", "veux", "voulez", "faire",
            "laisser", "savoir", "aller", "venir", "afin", "vient",
            "commence", "continue", "arrête", "essaye", "essaie", "évite");

    /** Determinants : apres eux vient un nom, jamais un verbe conjugue. */
    public static final Set<String> DETERMINANT = set(
            "le", "la", "les", "l'", "un", "une", "des", "du", "de", "d'",
            "ce", "cet", "cette", "ces", "mon", "ma", "mes", "ton", "ta",
            "tes", "son", "sa", "ses", "notre", "nos", "votre", "vos",
            "leur", "leurs", "quel", "quelle", "quelques", "chaque", "tout",
            "toute", "tous", "toutes", "quoi", "cause", "part", "titre",
            "peu", "propos", "moitié", "nouveau", "fond", "côté");

    /** Verbes qui n'existent qu'a la forme pronominale : "ce passe" -> "se passe". */
    public static final Set<String> PRONOMINAUX = set(
            "trouve", "trouvent", "passe", "passent", "souvient",
            "souviennent", "rappelle", "rappellent", "retrouve", "casse",
            "lance", "déroule", "produit", "situe", "plaint", "moque");

    /** Adverbes qu'on saute pour trouver le participe : "s'est pas passé". */
    public static final Set<String> ADVERBES = set(
            "pas", "plus", "jamais", "vraiment", "bien", "mal", "déjà",
            "encore", "toujours", "peut-être", "carrément", "totalement",
            "completement", "complètement", "quasi", "quasiment");

    /** Mots en -er qui ne sont PAS des verbes (piege de la regle -er/-é). */
    public static final Set<String> PAS_UN_VERBE = set(
            "hier", "cher", "fier", "hiver", "mer", "fer", "amer", "léger",
            "premier", "dernier", "entier", "particulier", "quartier",
            "clavier", "papier", "cahier", "ouvrier", "escalier", "métier",
            "pied", "sanglier", "février", "janvier", "acier", "loyer",
            "foyer", "danger", "berger", "verger", "boucher", "rocher",
            "clocher", "plancher", "chantier", "sentier", "panier", "grenier");

    /** Apres "a", ces mots trahissent la preposition "à" et pas le verbe avoir. */
    public static final Set<String> APRES_A_FORT = set(
            "quoi", "cause", "part", "titre", "propos", "peu", "moitié",
            "arrache", "aise", "heure", "époque", "fond", "côté", "nouveau",
            "condition", "priori", "peine", "force", "volonté", "distance",
            "chaque", "tous", "toutes", "personne", "jamais", "fond", "venir",
            "moins", "plus", "coup", "mort",
            "moi", "toi", "lui", "eux", "nous", "vous", "elles");

    /** Accord apres "ils / elles" : forme du singulier -> forme du pluriel. */
    public static final java.util.Map<String, String> VERS_PLURIEL = map(
            "fasse", "fassent",
            "est", "sont",
            "a", "ont",
            "va", "vont",
            "fait", "font",
            "peut", "peuvent",
            "veut", "veulent",
            "doit", "doivent",
            "sait", "savent",
            "dit", "disent",
            "prend", "prennent",
            "met", "mettent",
            "vient", "viennent",
            "avait", "avaient",
            "était", "étaient",
            "sera", "seront",
            "aura", "auront",
            "ferait", "feraient",
            "aurait", "auraient",
            "serait", "seraient");

    private static java.util.Map<String, String> map(String... kv) {
        java.util.Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static Set<String> set(String... items) {
        return new HashSet<>(Arrays.asList(items));
    }

    // ------------------------------------------------------------------
    //  Chargement
    // ------------------------------------------------------------------

    public static void load(Path configDir) {
        MOTS.clear();
        VERBES_ER.clear();
        BLANC.clear();

        readPairs(resource("/frcorrector/mots.txt"));
        readList(resource("/frcorrector/verbes.txt"), VERBES_ER);

        // Fichiers externes optionnels : le joueur peut les editer sans recompiler.
        try {
            Files.createDirectories(configDir);
            Path perso = configDir.resolve("mots.txt");
            if (Files.notExists(perso)) {
                Files.writeString(perso,
                        "# Tes corrections perso, format : fautif=correct\n"
                                + "# Exemple :\n"
                                + "# stp=s'il te plaît\n", StandardCharsets.UTF_8);
            }
            readPairs(Files.newInputStream(perso));

            Path blanc = configDir.resolve("ignorer.txt");
            if (Files.notExists(blanc)) {
                Files.writeString(blanc,
                        "# Un mot par ligne : jamais corrige (pseudos, noms d'items...)\n"
                                + "Okanyuu\nFiji\n", StandardCharsets.UTF_8);
            }
            readList(Files.newInputStream(blanc), BLANC);
        } catch (Exception ignored) {
            // pas de config = on tourne quand meme avec les dicos embarques
        }

        // Dictionnaire complet du francais (346 000 formes) pour les fautes
        // de frappe qu'aucune regle ne peut prevoir.
        Speller.load(resource("/frcorrector/lexique.txt.gz"),
                     resource("/frcorrector/jargon.txt"),
                     resource("/frcorrector/frequents.txt"),
                     BLANC);
    }

    private static InputStream resource(String path) {
        return Lexicon.class.getResourceAsStream(path);
    }

    private static void readPairs(InputStream in) {
        forEachLine(in, line -> {
            int eq = line.indexOf('=');
            if (eq > 0) {
                String k = Tokenizer.norm(line.substring(0, eq).trim());
                String v = line.substring(eq + 1).trim();
                if (!k.isEmpty() && !v.isEmpty()) MOTS.put(k, v);
            }
        });
    }

    private static void readList(InputStream in, Set<String> target) {
        forEachLine(in, line -> target.add(Tokenizer.deaccent(Tokenizer.norm(line.trim()))));
    }

    private static void forEachLine(InputStream in, java.util.function.Consumer<String> fn) {
        if (in == null) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                fn.accept(line);
            }
        } catch (Exception ignored) {
        }
    }

    private Lexicon() {}
}
