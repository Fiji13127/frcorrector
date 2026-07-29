package fr.fiji.corrector.engine;

/**
 * Un morceau de la phrase : soit un mot, soit un separateur (espaces, ponctuation).
 * "text" est le contenu d'origine, "replacement" ce qui sera ecrit a la place
 * (null = on ne touche pas).
 */
public class Token {
    public final String text;
    public final int start;
    public final boolean word;
    public String replacement;

    public Token(String text, int start, boolean word) {
        this.text = text;
        this.start = start;
        this.word = word;
    }

    /** Contenu actuel : la correction si elle existe, sinon l'original. */
    public String current() {
        return replacement != null ? replacement : text;
    }

    public boolean changed() {
        return replacement != null && !replacement.equals(text);
    }

    public void set(String s) {
        this.replacement = s;
    }
}
