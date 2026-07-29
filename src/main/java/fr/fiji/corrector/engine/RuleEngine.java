package fr.fiji.corrector.engine;

import java.util.ArrayList;
import java.util.List;

import static fr.fiji.corrector.engine.Lexicon.*;
import static fr.fiji.corrector.engine.Tokenizer.*;

/**
 * Analyse une phrase et propose une version corrigee.
 *
 * Philosophie : on ne corrige QUE ce qu'on sait reconnaitre avec certitude.
 * Un faux positif (souligner un pseudo) est bien plus penible qu'une faute
 * ratee, donc chaque regle est volontairement prudente.
 */
public final class RuleEngine {

    public static class Result {
        public final String original;
        public final String corrected;
        /** Intervalles [debut, fin[ modifies, dans les coordonnees de "corrected". */
        public final List<int[]> changes;

        Result(String original, String corrected, List<int[]> changes) {
            this.original = original;
            this.corrected = corrected;
            this.changes = changes;
        }

        public boolean hasChanges() {
            return !corrected.equals(original);
        }

        public int count() {
            return Math.max(changes.size(), hasChanges() ? 1 : 0);
        }
    }

    private final List<Token> tokens;
    private final List<Integer> wi = new ArrayList<>(); // indices des tokens "mot"

    private RuleEngine(String input) {
        this.tokens = Tokenizer.tokenize(input);
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i).word) wi.add(i);
        }
    }

    public static Result analyse(String input, boolean majusculeDebut) {
        List<int[]> none = new ArrayList<>();
        if (input == null) return new Result("", "", none);

        String trimmed = input.trim();
        if (trimmed.isEmpty()) return new Result(input, input, none);

        // Les commandes ne sont pas corrigees... sauf celles qui transportent
        // un vrai message : /msg PSEUDO texte, /r texte, /me texte.
        String prefixe = "";
        String corps = input;
        if (trimmed.startsWith("/")) {
            int coupe = debutDuMessage(input);
            if (coupe < 0) return new Result(input, input, none);
            prefixe = input.substring(0, coupe);
            corps = input.substring(coupe);
            if (corps.trim().isEmpty()) return new Result(input, input, none);
        }

        RuleEngine e = new RuleEngine(corps);
        e.passeDictionnaire();
        // L'orthographe d'abord : les regles de grammaire ont besoin de mots
        // correctement ecrits pour reconnaitre leur categorie.
        e.passeOrthographe();
        e.passeContexte();
        e.passePonctuation();
        if (majusculeDebut && prefixe.isEmpty()) e.passeMajuscule();
        Result r = e.build();

        if (prefixe.isEmpty()) return r;
        List<int[]> decales = new ArrayList<>();
        for (int[] x : r.changes) {
            decales.add(new int[]{x[0] + prefixe.length(), x[1] + prefixe.length()});
        }
        return new Result(prefixe + r.original, prefixe + r.corrected, decales);
    }

    /**
     * Pour un message commencant par "/", renvoie l'index ou commence le vrai
     * texte, ou -1 si la commande n'en transporte pas.
     *
     * "/msg Mydien setait pas pour toi" -> on saute "/msg " et "Mydien ",
     * on corrige le reste. "/give Okanyuu netherite 64" -> -1, on ne touche
     * a rien : ce sont des arguments techniques, pas une phrase.
     */
    private static int debutDuMessage(String s) {
        int i = 0;
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        if (i >= s.length() || s.charAt(i) != '/') return -1;
        i++;

        int debutCmd = i;
        while (i < s.length() && !Character.isWhitespace(s.charAt(i))) i++;
        String cmd = s.substring(debutCmd, i).toLowerCase();

        boolean avecCible = CMD_AVEC_CIBLE.contains(cmd);
        if (!avecCible && !CMD_TEXTE.contains(cmd)) return -1;

        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        if (avecCible) {
            // on saute le pseudo du destinataire, qu'il ne faut surtout pas corriger
            while (i < s.length() && !Character.isWhitespace(s.charAt(i))) i++;
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }
        return i >= s.length() ? -1 : i;
    }

    // ==================================================================
    //  PASSE 1 : corrections mot a mot (accents, apostrophes, typos)
    // ==================================================================

    private void passeDictionnaire() {
        for (int k = 0; k < wi.size(); k++) {
            Token t = tokens.get(wi.get(k));
            if (protege(t, k)) continue;

            String n = norm(t.text);
            String fix = MOTS.get(n);
            if (fix != null && !fix.equalsIgnoreCase(t.text)) {
                t.set(matchCase(t.text, fix));
            }
        }
    }

    /** Ne pas toucher : liste blanche, mots avec chiffres, majuscule en milieu de phrase. */
    private boolean protege(Token t, int k) {
        String n = norm(t.text);
        if (BLANC.contains(deaccent(n))) return true;
        for (char c : t.text.toCharArray()) {
            if (Character.isDigit(c)) return true;
        }
        // Majuscule alors qu'on n'est pas en debut de phrase => probablement un pseudo.
        if (k > 0 && Character.isUpperCase(t.text.charAt(0)) && !finDeProposition(k - 1)) {
            return true;
        }
        return false;
    }

    // ==================================================================
    //  PASSE 2 : regles contextuelles (les vraies fautes de francais)
    // ==================================================================

    private void passeContexte() {
        for (int k = 0; k < wi.size(); k++) {
            Token t = tokens.get(wi.get(k));
            if (protege(t, k)) continue;

            String w = mot(k);
            String prev = mot(k - 1);
            String next = mot(k + 1);

            if (accordSujet(t, k, w, next)) continue;

            switch (w) {

                // ---- sa / ça -------------------------------------------------
                case "sa" -> {
                    boolean ca = next == null
                            || finDeProposition(k)
                            || in(CLITIQUES, next)
                            || in(VERBES_CONJ, next)
                            || verbeSansAmbiguite(next)
                            || "tout".equals(prev) || "tous".equals(prev);
                    if (ca) remplace(t, "ça");
                }

                // ---- ont / on ------------------------------------------------
                case "ont" -> {
                    boolean sujetPluriel = in(SUJET_PLUR, prev);
                    if (!sujetPluriel) {
                        boolean on = prev == null
                                || in(CLITIQUES, next)
                                || in(VERBES_CONJ, next)
                                || verbeSansAmbiguite(next)
                                || (next != null && next.equals("va"));
                        if (on) {
                            remplace(t, "on");
                            accordeApresOn(k);
                        }
                    }
                }
                case "on" -> {
                    if ("ils".equals(prev) || "elles".equals(prev)) remplace(t, "ont");
                }

                // ---- a / à ---------------------------------------------------
                case "a" -> {
                    // "il a faire" n'existe pas : devant un infinitif, c'est toujours "à".
                    if (estInfinitif(next)) {
                        remplace(t, "à");
                    } else if (!SUJET_AVOIR.contains(noyau(prev)) && !nomPropreAvant(k)) {
                        // Sinon on n'ose que sur des indices tres surs, pour ne pas
                        // casser "mon frere a des soucis".
                        boolean debutDeProposition = finDeProposition(k - 1);
                        boolean marqueurFort = in(APRES_A_FORT, next);
                        if (marqueurFort || (debutDeProposition && in(DETERMINANT, next))) {
                            remplace(t, "à");
                        }
                    }
                }
                case "à" -> {
                    if (in(SUJET_SING, prev) && estParticipe(next)) {
                        remplace(t, "a");
                    }
                }

                // ---- s'est / c'est -------------------------------------------
                case "s'est" -> {
                    if (!estParticipe(sauteAdverbes(k))) remplace(t, "c'est");
                }
                case "s'était" -> {
                    if (!estParticipe(sauteAdverbes(k))) remplace(t, "c'était");
                }

                // ---- ce / se -------------------------------------------------
                case "se" -> {
                    if (next != null && NOMS_APRES_CE.contains(next)) {
                        remplace(t, "ce");
                    } else if (next != null && (next.equals("n'") || next.equals("est")
                            || next.equals("sont") || next.equals("sera")
                            || next.equals("était") || next.equals("qui")
                            || next.equals("que") || next.equals("dont"))) {
                        remplace(t, "ce");
                    }
                }
                case "ce" -> {
                    if (next != null && PRONOMINAUX.contains(next)) remplace(t, "se");
                }

                // ---- et / est ------------------------------------------------
                case "et" -> {
                    // "il et content" : apres un sujet, devant un adjectif ou un
                    // participe, "et" ne peut pas etre la conjonction.
                    boolean attribut = aTag(next, Speller.ADJ)
                            || aTag(next, Speller.PPAS)
                            || aTag(next, Speller.ADV);
                    if (in(SUJET_SING, prev) && next != null
                            && !in(VERBES_CONJ, next) && !in(CLITIQUES, next)
                            && (attribut || !aTag(next, Speller.NOM))) {
                        remplace(t, "est");
                    }
                }
                // ---- est / et -------------------------------------------------
                // "enchante ton epee est achete des fleches" : deux ordres
                // coordonnes, "est" ne peut pas etre le verbe etre. On ne se
                // lance que si un imperatif SANS SUJET precede : sinon
                // "mon epee est casse" deviendrait "mon epee et casse".
                case "est" -> {
                    if (aTag(next, Speller.IMPE) && !aTag(next, Speller.PPAS)
                            && imperatifIsoleAvant(k)) {
                        remplace(t, "et");
                    }
                }

                case "es" -> {
                    if (in(SUJET_SING, prev) && !"qui".equals(prev)) {
                        remplace(t, "est");
                    }
                }

                // ---- mes / mais ----------------------------------------------
                case "mes" -> {
                    if (next != null && (next.equals("je") || next.equals("tu")
                            || next.equals("il") || next.equals("on") || next.equals("c'")
                            || next.equals("bon") || next.equals("non") || next.equals("oui")
                            || next.equals("bref"))) {
                        remplace(t, "mais");
                    }
                }

                // ---- ou / où -------------------------------------------------
                case "ou" -> {
                    if ("là".equals(prev) || "la".equals(prev) || "partout".equals(prev)
                            || (next != null && (next.equals("est") || next.equals("sont")))) {
                        remplace(t, "où");
                    }
                }

                // ---- la / là -------------------------------------------------
                case "la" -> {
                    if ("bas".equals(next)) {
                        remplace(t, "là");
                        colleAvecTiret(k); // là-bas
                    } else if (finDeProposition(k) && demonstratifAvant(k)) {
                        remplace(t, "là");
                        colleAvecTiret(k - 1); // ce debat-là
                    }
                }

                // ---- son / sont ----------------------------------------------
                case "son" -> {
                    if (in(SUJET_PLUR, prev) && !"n'".equals(prev)) {
                        remplace(t, "sont");
                    }
                }

                // ---- rappel / rappelle ---------------------------------------
                case "rappel", "rapel" -> {
                    if (!"pour".equals(prev)) remplace(t, "rappelle");
                    else remplace(t, "rappel");
                }
                case "rappelle" -> {
                    if ("pour".equals(prev)) remplace(t, "rappel");
                }

                default -> {
                    if (!accordPluriel(t, k, w)) {
                        reglerInfinitifParticipe(t, k, w, prev);
                    }
                    accordParticipePasse(t, k);
                }
            }
        }
    }

    /**
     * Accord avec le sujet : "qu'ils ne fasse" -> "fassent",
     * "je n'est pas dormi" -> "je n'ai pas dormi".
     * Renvoie true si le token a ete traite.
     */
    private boolean accordSujet(Token t, int k, String w, String next) {
        // "j'attend" est un seul token : le sujet est colle au verbe.
        String sujet = w.startsWith("j'") ? "je" : noyau(sujetAvant(k));
        if (sujet == null) return false;

        if (sujet.equals("ils") || sujet.equals("elles")) {
            String pl = VERS_PLURIEL.get(noyau(w));
            if (pl != null) {
                remplace(t, remplaceNoyau(w, pl));
                return true;
            }
        }
        if (sujet.equals("je") || sujet.equals("j")) {
            String n = noyau(w);
            if (n.equals("est") || n.equals("es")) {
                remplace(t, remplaceNoyau(w, estParticipe(sauteAdverbes(k)) ? "ai" : "suis"));
                return true;
            }
            String f = AVEC_JE.get(n);
            if (f != null) {
                remplace(t, remplaceNoyau(w, f));
                return true;
            }
            // Cas general : la 1re personne se forme souvent en ajoutant un s
            // a la 3e ("il attend" / "j'attends"). On verifie dans le lexique.
            if (formeAvecS(t, w, n, Speller.P1SG)) return true;
        }
        if (sujet.equals("tu")) {
            String f = AVEC_TU.get(noyau(w));
            if (f != null) {
                remplace(t, remplaceNoyau(w, f));
                return true;
            }
            if (formeAvecS(t, w, noyau(w), Speller.P2SG)) return true;
        }
        return false;
    }

    /**
     * Passe d'une 3e personne du singulier a une 1re ou 2e en ajoutant un "s",
     * mais seulement si la forme obtenue existe vraiment avec la bonne personne.
     */
    private boolean formeAvecS(Token t, String w, String n, int personne) {
        if (n == null || n.endsWith("s") || n.endsWith("x")) return false;
        if (!Speller.est(n, Speller.P3SG)) return false;
        if (Speller.est(n, personne)) return false;      // deja correct
        String avecS = n + "s";
        if (!Speller.est(avecS, personne)) return false;
        remplace(t, remplaceNoyau(w, avecS));
        return true;
    }

    /** "ont avaient" -> "on avait" : on remet le verbe au singulier. */
    private void accordeApresOn(int k) {
        Token nt = tokenMot(k + 1);
        if (nt == null) return;
        String n = mot(k + 1);
        String fix = switch (n) {
            case "avaient" -> "avait";
            case "étaient" -> "était";
            case "sont" -> "est";
            case "ont" -> "a";
            case "vont" -> "va";
            case "font" -> "fait";
            case "peuvent" -> "peut";
            case "veulent" -> "veut";
            case "doivent" -> "doit";
            default -> null;
        };
        if (fix != null) remplace(nt, fix);
    }

    /**
     * Cherche un determinant pluriel a gauche, en sautant les adjectifs :
     * dans "les gros probleme", le declencheur est "les", pas "gros".
     */
    private boolean determinantPlurielAvant(int k) {
        for (int saut = 1; saut <= 3; saut++) {
            String p = mot(k - saut);
            if (p == null) return false;
            if (DET_PLURIEL.contains(p)) return true;
            if (!Speller.est(p, Speller.ADJ)) return false;   // ce n'est pas un adjectif : on s'arrete
        }
        return false;
    }

    /**
     * "les joueur" -> "les joueurs".
     * On ne le fait que si la forme plurielle existe vraiment dans le
     * dictionnaire, ce qui evite d'inventer des mots.
     */
    private boolean accordPluriel(Token t, int k, String w) {
        if (w.length() < 3 || !Speller.estPret()) return false;
        if (!determinantPlurielAvant(k)) return false;

        int tg = Speller.tags(w);
        if ((tg & (Speller.NOM | Speller.ADJ)) == 0) return false;   // ni nom ni adjectif
        if ((tg & (Speller.PL | Speller.INV)) != 0) return false;    // deja pluriel ou invariable
        if ((tg & Speller.SG) == 0) return false;

        // "journal" -> "journaux" avant d'essayer le simple "s"
        if (w.endsWith("al")) {
            String aux = w.substring(0, w.length() - 2) + "aux";
            if (Speller.est(aux, Speller.PL)) {
                remplace(t, aux);
                return true;
            }
        }
        String pl = w + "s";
        if (Speller.est(pl, Speller.PL)) {
            remplace(t, pl);
            return true;
        }
        return false;
    }

    private void reglerInfinitifParticipe(Token t, int k, String w, String prev) {
        // "il faut pas oublier" : le declencheur est "faut", pas "pas".
        String utile = motAvantUtile(k);
        if (utile != null) prev = utile;
        if (prev == null) return;

        // Version generique : le lexique sait si le mot est un infinitif ou un
        // participe, plus besoin de lister les verbes un par un.
        if (Speller.estPret()) {
            if (w.endsWith("er") && aTag(w, Speller.INF) && in(AUX, prev)) {
                String pp = w.substring(0, w.length() - 2) + "é";
                if (Speller.est(pp, Speller.PPAS)) {
                    remplace(t, pp);
                    return;
                }
            }
            if (w.endsWith("é") && aTag(w, Speller.PPAS)
                    && in(DECLENCHE_INF, prev) && !in(AUX, prev)) {
                String inf = w.substring(0, w.length() - 1) + "er";
                if (Speller.est(inf, Speller.INF)) {
                    remplace(t, inf);
                    return;
                }
            }
            // "il est casse" -> "cassé", "j'ai trouve" -> "trouvé".
            // Deux garde-fous : le mot ne doit pas etre un adjectif (sinon
            // "il est calme" deviendrait "calmé"), ni faire partie des
            // expressions figees avec avoir ("j'ai envie", "j'ai marre").
            if (w.endsWith("e") && in(AUX, prev) && !APRES_AVOIR.contains(w)
                    && aTag(w, Speller.VER) && !aTag(w, Speller.ADJ)) {
                String pp = w.substring(0, w.length() - 1) + "é";
                if (Speller.est(pp, Speller.PPAS)) {
                    remplace(t, pp);
                }
            }
            return;
        }

        // Repli sur la liste ecrite a la main tant que le lexique n'est pas pret.
        String plain = deaccent(w);
        if (plain.endsWith("er") && !PAS_UN_VERBE.contains(w) && VERBES_ER.contains(plain)) {
            if (in(AUX, prev)) {
                remplace(t, w.substring(0, w.length() - 2) + "é");
            }
        } else if (w.endsWith("é")) {
            String inf = deaccent(w.substring(0, w.length() - 1)) + "er";
            if (VERBES_ER.contains(inf) && in(DECLENCHE_INF, prev) && !in(AUX, prev)) {
                remplace(t, w.substring(0, w.length() - 1) + "er");
            }
        }
    }

    // ==================================================================
    //  PASSE 3 : orthographe pure (mot absent du dictionnaire francais)
    // ==================================================================

    private void passeOrthographe() {
        if (!Speller.estPret()) return;
        for (int k = 0; k < wi.size(); k++) {
            Token t = tokens.get(wi.get(k));
            if (t.changed()) continue;      // deja traite par une regle
            if (protege(t, k)) continue;    // pseudo, chiffre, liste blanche
            String w = norm(t.current());
            String s = Speller.suggestion(w);
            if (s != null && !s.equals(w)) remplace(t, s);
        }
    }

    // ==================================================================
    //  PASSE 4 : ponctuation et majuscule
    // ==================================================================

    private void passePonctuation() {
        for (Token t : tokens) {
            if (t.word) continue;
            String s = t.current();
            // espace avant une virgule / un point : pas en francais
            String fixed = s.replaceAll("\\s+([,.])", "$1");
            // virgule collee au mot suivant
            fixed = fixed.replaceAll("([,;])(?=\\S)", "$1 ");
            if (!fixed.equals(s)) t.set(fixed);
        }
    }

    private void passeMajuscule() {
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (!t.word) continue;
            String s = t.current();
            if (!s.isEmpty() && Character.isLowerCase(s.charAt(0))) {
                t.set(Character.toUpperCase(s.charAt(0)) + s.substring(1));
            }
            return; // seulement le tout premier mot
        }
    }

    // ==================================================================
    //  Utilitaires
    // ==================================================================

    /** "j'ai" -> "ai" : la partie utile apres la derniere apostrophe. */
    private static String noyau(String w) {
        if (w == null) return null;
        int i = w.lastIndexOf('\'');
        return i < 0 ? w : w.substring(i + 1);
    }

    private static String remplaceNoyau(String w, String nouveau) {
        int i = w.lastIndexOf('\'');
        return i < 0 ? nouveau : w.substring(0, i + 1) + nouveau;
    }

    /**
     * Appartenance "intelligente" : "j'ai" compte comme "ai",
     * "n'est" compte aussi comme "n'". Sinon les mots elides passent au travers.
     */
    private static boolean in(java.util.Set<String> set, String w) {
        if (w == null) return false;
        if (set.contains(w)) return true;
        int i = w.lastIndexOf('\'');
        if (i >= 0) {
            if (set.contains(w.substring(i + 1))) return true;
            if (set.contains(w.substring(0, i + 1))) return true;
        }
        return false;
    }

    /** Remonte avant les petits mots (ne, se, le...) pour trouver le vrai sujet. */
    private String sujetAvant(int k) {
        int j = k - 1;
        while (j >= 0) {
            String w = mot(j);
            if (w == null) return null;
            if (CLITIQUES.contains(w)) { j--; continue; }
            return w;
        }
        return null;
    }

    private Token tokenMot(int k) {
        if (k < 0 || k >= wi.size()) return null;
        return tokens.get(wi.get(k));
    }

    /** Le k-ieme mot, normalise, dans son etat courant. null si hors limites. */
    private String mot(int k) {
        Token t = tokenMot(k);
        return t == null ? null : norm(t.current());
    }

    private void remplace(Token t, String s) {
        t.set(matchCase(t.current(), s));
    }

    /** Y a-t-il une ponctuation forte juste apres le k-ieme mot ? */
    private boolean finDeProposition(int k) {
        if (k < 0 || k >= wi.size()) return true;
        int idx = wi.get(k);
        if (idx + 1 >= tokens.size()) return true;
        Token sep = tokens.get(idx + 1);
        if (sep.word) return false;
        String s = sep.text;
        return s.contains(".") || s.contains(",") || s.contains("!")
                || s.contains("?") || s.contains(";") || s.contains("\u2026");
    }

    /** Le mot d'avant ressemble-t-il a un pseudo / nom propre ? */
    private boolean nomPropreAvant(int k) {
        Token p = tokenMot(k - 1);
        if (p == null) return false;
        String s = p.current();
        return !s.isEmpty() && Character.isUpperCase(s.charAt(0)) && !finDeProposition(k - 2);
    }

    private boolean demonstratifAvant(int k) {
        String p2 = mot(k - 2);
        return p2 != null && (p2.equals("ce") || p2.equals("cet")
                || p2.equals("cette") || p2.equals("ces"));
    }

    /** Transforme l'espace situe apres le k-ieme mot en trait d'union. */
    private void colleAvecTiret(int k) {
        if (k < 0 || k >= wi.size()) return;
        int idx = wi.get(k);
        if (idx + 1 < tokens.size() && !tokens.get(idx + 1).word) {
            Token sep = tokens.get(idx + 1);
            if (sep.current().equals(" ")) sep.set("-");
        }
    }

    /**
     * Y a-t-il, avant le k-ieme mot et dans la meme proposition, un imperatif
     * qui n'a pas de sujet devant lui ? C'est la signature d'une phrase a
     * l'ordre : "enchante ton epee...", "va au spawn...".
     */
    private boolean imperatifIsoleAvant(int k) {
        for (int j = k - 1; j >= 0 && j >= k - 8; j--) {
            if (finDeProposition(j)) break;          // on ne sort pas de la proposition
            String w = mot(j);
            if (w == null) break;
            if (!aTag(w, Speller.IMPE)) continue;

            String avant = mot(j - 1);
            if (avant == null) return true;          // l'ordre ouvre la phrase
            if (in(SUJET_SING, avant) || in(SUJET_PLUR, avant)) continue;
            if (avant.equals("qui") || avant.equals("que") || avant.equals("qu'")) continue;
            if (aTag(avant, Speller.DET) || aTag(avant, Speller.NOM)) continue;
            return true;
        }
        return false;
    }

    /**
     * Accord du participe passe avec le sujet, apres le verbe etre.
     * "elle est venu" -> "venue", "les joueurs sont banni" -> "bannis",
     * "mon epee est casse" -> "cassee".
     *
     * Vaut aussi bien pour les verbes de mouvement que pour le passif :
     * apres "etre", le participe s'accorde toujours avec le sujet.
     */
    private void accordParticipePasse(Token t, int k) {
        if (!Speller.estPret()) return;
        String w = norm(t.current());

        // On ne corrige que le cas frequent : participe laisse au masculin singulier.
        int tw = Speller.tags(w);
        if ((tw & Speller.PPAS) == 0) return;
        if ((tw & Speller.MAS) == 0 || (tw & Speller.SG) == 0) return;
        if ((tw & (Speller.FEM | Speller.PL | Speller.INV)) != 0) return;

        int jAux = indexAvantUtile(k);
        if (jAux < 0 || !ETRE.contains(mot(jAux))) return;

        int gn = genreNombreSujet(jAux);
        boolean feminin = (gn & Speller.FEM) != 0;
        boolean pluriel = (gn & Speller.PL) != 0;
        if (!feminin && !pluriel) return;

        String cible = w + (feminin ? "e" : "") + (pluriel ? "s" : "");
        if (Speller.est(cible, Speller.PPAS)) remplace(t, cible);
    }

    /** Index du mot precedent, adverbes sautes. */
    private int indexAvantUtile(int k) {
        int j = k - 1;
        while (j >= 0 && ADVERBES.contains(mot(j))) j--;
        return j;
    }

    /**
     * Genre et nombre du sujet, en remontant depuis le verbe.
     * Saute les petits mots, et surtout ignore les complements introduits par
     * "de" : dans "la liste des joueurs est...", le sujet est "liste", pas
     * "joueurs".
     */
    private int genreNombreSujet(int jVerbe) {
        int j = jVerbe - 1;
        for (int garde = 0; j >= 0 && garde < 8; garde++, j--) {
            String w = mot(j);
            if (w == null) return 0;
            if (in(CLITIQUES, w) || w.equals("qui")) continue;

            // Genre indeterminable : on s'abstient.
            if (w.equals("je") || w.equals("tu") || w.equals("on")
                    || w.equals("nous") || w.equals("vous")
                    || w.equals("ce") || w.equals("c'") || w.equals("ça")) return 0;

            int tw = Speller.tags(w);
            if ((tw & (Speller.PRO | Speller.NOM)) == 0) return 0;

            // Nom complement ("des joueurs") : le vrai sujet est plus a gauche.
            String avant = mot(j - 1);
            if (avant != null && (avant.equals("de") || avant.equals("des")
                    || avant.equals("du") || avant.equals("d'"))) continue;

            boolean mas = (tw & Speller.MAS) != 0, fem = (tw & Speller.FEM) != 0;
            boolean sg = (tw & Speller.SG) != 0, pl = (tw & Speller.PL) != 0;
            if ((tw & Speller.INV) != 0) return 0;

            // Nom ambigu ("porte" est etiquete masculin ET feminin) : c'est le
            // determinant qui tranche. Mais on garde la priorite au nom quand
            // il est clair, car "mon epee" est feminin malgre "mon".
            if (mas && fem) {
                if (avant == null) return 0;
                if (DET_FEM_SG.contains(avant)) { fem = true; mas = false; sg = true; pl = false; }
                else if (DET_MAS_SG.contains(avant)) { mas = true; fem = false; sg = true; pl = false; }
                else if (DET_PLURIEL.contains(avant)) { return Speller.PL; }
                else return 0;
            }
            if (sg && pl) {
                if (avant != null && DET_PLURIEL.contains(avant)) { pl = true; sg = false; }
                else if (avant != null && (DET_FEM_SG.contains(avant) || DET_MAS_SG.contains(avant))) { sg = true; pl = false; }
                else return 0;
            }
            return (mas ? Speller.MAS : 0) | (fem ? Speller.FEM : 0)
                 | (sg ? Speller.SG : 0) | (pl ? Speller.PL : 0);
        }
        return 0;
    }

    /** Le mot avant le k-ieme, en sautant les adverbes ("il faut pas oublier"). */
    private String motAvantUtile(int k) {
        int j = k - 1;
        String w = mot(j);
        while (w != null && ADVERBES.contains(w)) {
            j--;
            w = mot(j);
        }
        return w;
    }

    /** Le mot apres le k-ieme, en sautant les adverbes ("s'est pas passé"). */
    private String sauteAdverbes(int k) {
        int j = k + 1;
        String w = mot(j);
        while (w != null && ADVERBES.contains(w)) {
            j++;
            w = mot(j);
        }
        return w;
    }

    /**
     * Forme conjuguee d'apres le lexique, mais SEULEMENT si le mot n'est pas
     * aussi un nom ou un adjectif. "devrait" est un verbe et rien d'autre :
     * on peut s'y fier. "table" ou "marche" sont les deux a la fois, on ne
     * risque donc pas de transformer "sa table" en "ça table".
     */
    private static boolean verbeSansAmbiguite(String w) {
        if (w == null) return false;
        String n = noyau(w);
        int t = Speller.tags(n);
        if ((t & Speller.VER) == 0) return false;
        return (t & (Speller.NOM | Speller.ADJ)) == 0;
    }

    private static boolean aTag(String w, int drapeau) {
        return w != null && Speller.est(noyau(w), drapeau);
    }

    private boolean estInfinitif(String w) {
        if (aTag(w, Speller.INF)) return true;
        if (w == null) return false;
        if (PAS_UN_VERBE.contains(w)) return false;
        String p = deaccent(w);
        if (VERBES_ER.contains(p)) return true;
        return switch (p) {
            case "faire", "dire", "voir", "avoir", "etre", "prendre", "mettre",
                 "venir", "partir", "sortir", "finir", "choisir", "revenir",
                 "savoir", "pouvoir", "vouloir", "devoir", "attendre",
                 "repondre", "vendre", "perdre", "rendre", "comprendre",
                 "apprendre", "reussir", "ouvrir", "courir", "boire", "lire",
                 "ecrire", "construire", "detruire", "rejoindre", "aller" -> true;
            default -> false;
        };
    }

    private boolean estParticipe(String w) {
        if (w == null) return false;
        if (aTag(w, Speller.PPAS)) return true;
        String p = deaccent(w);
        if (p.equals("ete") || p.equals("eu")) return true;
        if (w.endsWith("é") || w.endsWith("ée") || w.endsWith("és") || w.endsWith("ées")) return true;
        // Participe tape sans accent : "s'est tromp[e] de salon"
        if (p.length() > 2 && p.endsWith("e")
                && VERBES_ER.contains(p.substring(0, p.length() - 1) + "er")) {
            return true;
        }
        return switch (p) {
            case "fait", "dit", "mis", "pris", "venu", "allé", "alle", "produit",
                 "compris", "appris", "vu", "su", "pu", "voulu", "recu",
                 "perdu", "rendu", "vendu", "attendu", "repondu", "fini",
                 "dormi", "senti", "menti", "reussi", "choisi", "grandi",
                 "rempli", "agi", "obei", "sali", "trahi", "cru", "connu",
                 "parti", "sorti", "servi", "suivi", "ouvert", "mort" -> true;
            default -> false;
        };
    }

    // ==================================================================
    //  Reconstruction
    // ==================================================================

    private Result build() {
        StringBuilder sb = new StringBuilder();
        StringBuilder orig = new StringBuilder();
        List<int[]> changes = new ArrayList<>();

        for (Token t : tokens) {
            String out = t.current();
            if (t.word && t.changed()) {
                changes.add(new int[]{sb.length(), sb.length() + out.length()});
            }
            sb.append(out);
            orig.append(t.text);
        }
        return new Result(orig.toString(), sb.toString(), changes);
    }
}
