package fr.fiji.corrector.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Tokenizer {

    /** Un mot = des lettres, eventuellement collees par des apostrophes (qu'ils, s'est, l'event). */
    private static final Pattern WORD =
            Pattern.compile("[\\p{L}]+(?:['\u2019][\\p{L}]+)*");

    private Tokenizer() {}

    public static List<Token> tokenize(String s) {
        List<Token> out = new ArrayList<>();
        Matcher m = WORD.matcher(s);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) {
                out.add(new Token(s.substring(last, m.start()), last, false));
            }
            out.add(new Token(m.group(), m.start(), true));
            last = m.end();
        }
        if (last < s.length()) {
            out.add(new Token(s.substring(last), last, false));
        }
        return out;
    }

    /** minuscule + apostrophe typographique ramenee a l'apostrophe simple. */
    public static String norm(String s) {
        return s.toLowerCase().replace('\u2019', '\'');
    }

    /** Enleve les accents : "râlé" -> "rale". Sert a comparer avec les listes. */
    public static String deaccent(String s) {
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD);
        return n.replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
    }

    /** Recopie la casse du modele sur le remplacement (Sa -> Ça). */
    public static String matchCase(String original, String replacement) {
        if (original.isEmpty() || replacement.isEmpty()) return replacement;
        if (Character.isUpperCase(original.charAt(0))) {
            return Character.toUpperCase(replacement.charAt(0)) + replacement.substring(1);
        }
        return replacement;
    }
}
