package fr.fiji.corrector.engine;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * Correcteur par dictionnaire : tout mot absent du francais est suspect,
 * et on lui cherche le voisin le plus proche (distance d'edition).
 *
 * C'est ce qui attrape les fautes de frappe qu'aucune regle ne peut prevoir
 * ("normalment" -> "normalement").
 *
 * Stockage : un tableau trie par longueur de mot. La recherche d'appartenance
 * est une dichotomie, la recherche de candidats ne balaye que les mots de
 * longueur voisine commencant par la meme lettre. Pas de HashSet geant :
 * 346 000 mots tiennent dans une quinzaine de Mo.
 */
public final class Speller {

    private static final int LONGUEUR_MAX = 40;
    /** En dessous de cette longueur, trop d'homonymes pour oser une vraie retouche. */
    private static final int LONGUEUR_MINI = 5;
    /** Mais on accepte plus court pour la simple restitution d'accents ("epee" -> "épée"). */
    private static final int LONGUEUR_MINI_ACCENT = 3;

    private static String[][] parLongueur = new String[LONGUEUR_MAX][];
    private static int[][] etiquettes = new int[LONGUEUR_MAX][];
    private static Map<String, String[]> paquets = new HashMap<>();
    private static final Set<String> JARGON = new HashSet<>();
    /** Mots courants : gagnent en cas d'egalite entre plusieurs candidats. */
    private static final Set<String> FREQUENTS = new HashSet<>();
    private static volatile boolean pret = false;

    /** Prefixes d'elision valides : on ne verifie que ce qu'il y a apres. */
    private static final Set<String> ELISIONS = new HashSet<>(Arrays.asList(
            "l'", "d'", "j'", "n'", "s'", "c'", "m'", "t'", "qu'",
            "jusqu'", "lorsqu'", "puisqu'", "quoiqu'", "aujourd'"));

    // Etiquettes grammaticales, generees depuis le dictionnaire Dicollecte.
    // L'ordre doit correspondre a celui du script outils-expand-dicollecte.py
    public static final int NOM = 1, ADJ = 1 << 1, VER = 1 << 2, INF = 1 << 3,
            PPAS = 1 << 4, ADV = 1 << 5, DET = 1 << 6, PRO = 1 << 7,
            PREP = 1 << 8, CONJ = 1 << 9, NPR = 1 << 10, MAS = 1 << 11,
            FEM = 1 << 12, SG = 1 << 13, PL = 1 << 14, INV = 1 << 15,
            P3SG = 1 << 16, P3PL = 1 << 17, P1SG = 1 << 18, P2SG = 1 << 19,
            IMPE = 1 << 20;

    public static boolean estPret() {
        return pret;
    }

    // ==================================================================
    //  Chargement
    // ==================================================================

    public static void load(InputStream dicoGz, InputStream jargon,
                            InputStream frequents, Collection<String> extra) {
        List<List<String>> paries = new ArrayList<>();
        for (int i = 0; i < LONGUEUR_MAX; i++) paries.add(new ArrayList<>());

        lire(jargon, w -> JARGON.add(w));
        lire(frequents, w -> FREQUENTS.add(w));
        if (extra != null) for (String w : extra) JARGON.add(Tokenizer.norm(w));

        List<List<Integer>> tagsPar = new ArrayList<>();
        for (int i = 0; i < LONGUEUR_MAX; i++) tagsPar.add(new ArrayList<>());

        if (dicoGz != null) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new GZIPInputStream(dicoGz), StandardCharsets.UTF_8), 1 << 16)) {
                String line;
                while ((line = r.readLine()) != null) {
                    int tab0 = line.indexOf('\t');
                    String mot = tab0 < 0 ? line : line.substring(0, tab0);
                    int tag = 0;
                    if (tab0 >= 0) {
                        try {
                            tag = Integer.parseInt(line.substring(tab0 + 1).trim(), 16);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    int n = mot.length();
                    if (n >= 2 && n < LONGUEUR_MAX) {
                        paries.get(n).add(mot);
                        tagsPar.get(n).add(tag);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        String[][] tab = new String[LONGUEUR_MAX][];
        int[][] tg = new int[LONGUEUR_MAX][];
        Map<String, String[]> pq = new HashMap<>();
        for (int n = 0; n < LONGUEUR_MAX; n++) {
            List<String> l = paries.get(n);
            tab[n] = l.toArray(new String[0]);
            List<Integer> lt = tagsPar.get(n);
            int[] t = new int[lt.size()];
            for (int i = 0; i < t.length; i++) t[i] = lt.get(i);
            tg[n] = t;
            // Les mots arrivent deja tries : on garde l'ordre pour la dichotomie.
            Map<Character, List<String>> parLettre = new HashMap<>();
            for (String w : l) {
                parLettre.computeIfAbsent(sansAccent(w.charAt(0)), c -> new ArrayList<>()).add(w);
            }
            for (Map.Entry<Character, List<String>> e : parLettre.entrySet()) {
                pq.put(e.getKey() + ":" + n, e.getValue().toArray(new String[0]));
            }
        }
        parLongueur = tab;
        etiquettes = tg;
        paquets = pq;
        pret = true;
    }

    private static void lire(InputStream in, java.util.function.Consumer<String> fn) {
        if (in == null) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim().toLowerCase();
                if (line.isEmpty() || line.startsWith("#")) continue;
                fn.accept(line);
            }
        } catch (Exception ignored) {
        }
    }

    /** Diagnostic : ce mot fait-il partie de la liste des mots courants ? */
    public static boolean estFrequent(String mot) {
        return FREQUENTS.contains(mot);
    }

    static String[] paquet(String cle) { return paquets.get(cle); }

    public static int taille() {
        int t = 0;
        for (String[] a : parLongueur) if (a != null) t += a.length;
        return t;
    }

    // ==================================================================
    //  Interrogation
    // ==================================================================

    /** Etiquettes grammaticales du mot, 0 s'il est inconnu. */
    public static int tags(String mot) {
        if (mot == null || mot.isEmpty()) return 0;
        int n = mot.length();
        if (n >= LONGUEUR_MAX) return 0;
        String[] a = parLongueur[n];
        if (a == null) return 0;
        int i = Arrays.binarySearch(a, mot);
        if (i < 0) return 0;
        int[] t = etiquettes[n];
        return (t == null || i >= t.length) ? 0 : t[i];
    }

    public static boolean est(String mot, int drapeau) {
        return (tags(mot) & drapeau) != 0;
    }

    /** Forme conjuguee (hors infinitif et participe passe seul). */
    public static boolean estVerbeConjugue(String mot) {
        return est(mot, VER);
    }

    public static boolean connu(String mot) {
        if (mot == null || mot.isEmpty()) return true;
        if (JARGON.contains(mot)) return true;
        int n = mot.length();
        if (n >= LONGUEUR_MAX) return true;
        String[] a = parLongueur[n];
        return a != null && Arrays.binarySearch(a, mot) >= 0;
    }

    /**
     * Propose une correction pour un mot inconnu, ou null si rien de sur.
     * Le mot doit etre en minuscules et normalise.
     */
    public static String suggestion(String mot) {
        if (!pret || mot == null) return null;

        // Elision : on ne corrige que la partie utile ("l'evenemnt" -> prefixe + suggestion)
        String prefixe = "";
        String corps = mot;
        int ap = mot.lastIndexOf('\'');
        if (ap >= 0) {
            prefixe = mot.substring(0, ap + 1);
            corps = mot.substring(ap + 1);
            if (!ELISIONS.contains(prefixe)) return null;
        }

        int taille = corps.length();
        if (taille < LONGUEUR_MINI_ACCENT) return null;
        if (connu(corps)) return null;

        // Mot court : on n'autorise que la distance 0, c'est-a-dire uniquement
        // la remise des accents. Aucune lettre n'est ajoutee ni changee.
        int maxDist = taille < LONGUEUR_MINI ? 0 : (taille >= 8 ? 2 : 1);
        List<String> meilleurs = new ArrayList<>();
        int meilleureDist = maxDist;

        // Passe rapide : meme premiere lettre, longueur voisine.
        char c0 = sansAccent(corps.charAt(0));
        for (int n = corps.length() - maxDist; n <= corps.length() + maxDist; n++) {
            if (n < 2 || n >= LONGUEUR_MAX) continue;
            String[] paquet = paquets.get(c0 + ":" + n);
            if (paquet == null) continue;
            for (String cand : paquet) {
                int d = distance(corps, cand, meilleureDist);
                if (d < 0) continue;
                if (d < meilleureDist) {
                    meilleureDist = d;
                    meilleurs.clear();
                    meilleurs.add(cand);
                } else if (d == meilleureDist && meilleurs.size() < 24) {
                    meilleurs.add(cand);
                }
            }
        }

        // Passe complete si la premiere lettre est elle-meme fautive.
        if (meilleurs.isEmpty()) {
            for (int n = corps.length() - 1; n <= corps.length() + 1; n++) {
                if (n < 2 || n >= LONGUEUR_MAX) continue;
                String[] a = parLongueur[n];
                if (a == null) continue;
                for (String cand : a) {
                    int d = distance(corps, cand, meilleureDist);
                    if (d < 0) continue;
                    if (d < meilleureDist) {
                        meilleureDist = d;
                        meilleurs.clear();
                        meilleurs.add(cand);
                    } else if (d == meilleureDist && meilleurs.size() < 24) {
                        meilleurs.add(cand);
                    }
                }
            }
        }

        String choisi = departager(corps, meilleurs);
        return choisi == null ? null : prefixe + choisi;
    }

    /**
     * Plusieurs mots sont a la meme distance : on tranche, ou on renonce.
     * Priorite : mot courant > plus long prefixe commun. En cas d'egalite
     * persistante on ne propose rien, plutot que de suggerer au hasard.
     */
    private static String departager(String mot, List<String> candidats) {
        if (candidats.isEmpty()) return null;

        // 0. Un accent tape est un accent voulu. "reparé" vient de "réparé",
        //    jamais de "répare" : on elimine les candidats qui effacent un accent.
        List<String> compatibles = new ArrayList<>();
        for (String c : candidats) if (accentsCompatibles(mot, c)) compatibles.add(c);
        if (!compatibles.isEmpty()) candidats = compatibles;

        // 1. "événement" et "évènement" sont le meme mot : accents aux memes
        //    positions, seule leur forme change -> on ne garde qu'une graphie.
        //    En revanche "côte", "coté" et "côté" ont leurs accents a des places
        //    differentes : ce sont trois mots distincts, il ne faut pas les fondre.
        List<String> uniques = new ArrayList<>();
        for (String c : candidats) {
            boolean dejaVu = false;
            for (String u : uniques) {
                if (memeMot(u, c)) { dejaVu = true; break; }
            }
            if (!dejaVu) uniques.add(c);
        }
        if (uniques.size() == 1) return uniques.get(0);

        // 2. Une faute de frappe change rarement la derniere lettre :
        //    "heurs" -> "heures" plutot que "heure".
        char fin = sansAccent(mot.charAt(mot.length() - 1));
        List<String> memeFin = new ArrayList<>();
        for (String c : uniques) {
            if (sansAccent(c.charAt(c.length() - 1)) == fin) memeFin.add(c);
        }
        List<String> reste = memeFin.isEmpty() ? uniques : memeFin;
        if (reste.size() == 1) return reste.get(0);

        // 3. Priorite aux mots courants.
        List<String> courants = new ArrayList<>();
        for (String c : reste) if (FREQUENTS.contains(c)) courants.add(c);
        if (courants.size() == 1) return courants.get(0);
        if (!courants.isEmpty()) reste = courants;

        // 4. Le plus long prefixe commun. Si egalite, on renonce plutot
        //    que de proposer un mot au hasard.
        int meilleur = -1;
        String gagnant = null;
        boolean exaequo = false;
        for (String c : reste) {
            int n = prefixeCommun(mot, c);
            if (n > meilleur) {
                meilleur = n;
                gagnant = c;
                exaequo = false;
            } else if (n == meilleur) {
                exaequo = true;
            }
        }
        if (exaequo || gagnant == null) return null;

        // Garde-fou : une faute de frappe conserve presque toujours le debut
        // du mot. Sans ca, "tchat" devient "tachat" et "jarrive" devient
        // "arrive", ce qui est pire que de ne rien proposer.
        int mini = mot.length() >= 6 ? 3 : 2;
        return prefixeCommun(mot, gagnant) >= mini ? gagnant : null;
    }

    static String deacc(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) b.append(sansAccent(s.charAt(i)));
        return b.toString();
    }

    /**
     * Deux graphies du meme mot, ou deux mots differents ?
     *
     * "événement" / "évènement" : meme mot, l'accent aigu et l'accent grave
     * sont deux orthographes admises depuis la reforme de 1990.
     * "pêcher" / "pécher" : mots differents, l'accent circonflexe change le sens.
     * "côte" / "coté" : mots differents, l'accent n'est meme pas au meme endroit.
     */
    private static boolean memeMot(String a, String b) {
        if (a.length() != b.length()) return false;
        for (int i = 0; i < a.length(); i++) {
            char x = a.charAt(i), y = b.charAt(i);
            if (x == y) continue;
            boolean variante = (x == 'é' || x == 'è') && (y == 'é' || y == 'è');
            if (!variante) return false;
        }
        return true;
    }

    /** Le candidat conserve-t-il tous les accents deja presents dans le mot tape ? */
    private static boolean accentsCompatibles(String tape, String candidat) {
        if (tape.length() != candidat.length()) return true;   // non applicable
        for (int i = 0; i < tape.length(); i++) {
            char c = tape.charAt(i);
            if (c != sansAccent(c) && candidat.charAt(i) != c) return false;
        }
        return true;
    }

    private static int prefixeCommun(String a, String b) {
        int n = Math.min(a.length(), b.length());
        int i = 0;
        while (i < n && sansAccent(a.charAt(i)) == sansAccent(b.charAt(i))) i++;
        return i;
    }

    // ==================================================================
    //  Distance d'edition, accents ignores, avec abandon anticipe
    // ==================================================================

    /** Renvoie la distance, ou -1 si elle depasse "max". */
    static int distance(String a, String b, int max) {
        int la = a.length(), lb = b.length();
        if (Math.abs(la - lb) > max) return -1;

        int[] prec = new int[lb + 1];
        int[] cour = new int[lb + 1];
        for (int j = 0; j <= lb; j++) prec[j] = j;

        for (int i = 1; i <= la; i++) {
            cour[0] = i;
            int mini = cour[0];
            char ca = sansAccent(a.charAt(i - 1));
            int deb = Math.max(1, i - max);
            int fin = Math.min(lb, i + max);
            if (deb > 1) cour[deb - 1] = max + 1;
            for (int j = deb; j <= fin; j++) {
                int cout = (ca == sansAccent(b.charAt(j - 1))) ? 0 : 1;
                int v = Math.min(Math.min(cour[j - 1] + 1, prec[j] + 1), prec[j - 1] + cout);
                cour[j] = v;
                if (v < mini) mini = v;
            }
            if (fin < lb) cour[fin + 1] = max + 1;
            if (mini > max) return -1;
            int[] tmp = prec; prec = cour; cour = tmp;
        }
        int d = prec[lb];
        return d > max ? -1 : d;
    }

    /** Retire l'accent d'un caractere, sans passer par Normalizer (trop lent ici). */
    static char sansAccent(char c) {
        return switch (c) {
            case 'à', 'â', 'ä', 'á', 'ã' -> 'a';
            case 'é', 'è', 'ê', 'ë' -> 'e';
            case 'î', 'ï', 'í', 'ì' -> 'i';
            case 'ô', 'ö', 'ó', 'ò', 'õ' -> 'o';
            case 'ù', 'û', 'ü', 'ú' -> 'u';
            case 'ç' -> 'c';
            case 'ÿ', 'ý' -> 'y';
            case 'ñ' -> 'n';
            case 'œ' -> 'o';
            case 'æ' -> 'a';
            default -> c;
        };
    }

    private Speller() {}
}
