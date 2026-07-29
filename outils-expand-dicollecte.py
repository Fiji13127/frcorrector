# -*- coding: utf-8 -*-
"""Deplie le dictionnaire hunspell de Dicollecte en un lexique etiquete.
   Chaque forme flechie recoit ses categories grammaticales."""
import re, sys, gzip, collections

AFF = "/usr/share/hunspell/fr.aff"
DIC = "/usr/share/hunspell/fr.dic"

# ---------- 1. lecture des regles d'affixes ----------
sfx = collections.defaultdict(list)   # flag -> [(strip, add, cond_re, morph)]
with open(AFF, encoding="utf-8") as f:
    for line in f:
        if not line.startswith("SFX "):
            continue
        p = line.split()
        if len(p) < 4:
            continue
        flag = p[1]
        if p[2] in ("Y", "N") and p[3].isdigit():
            continue                       # ligne d'en-tete du groupe
        strip, add, cond = p[2], p[3], p[4] if len(p) > 4 else "."
        add = add.split("/")[0]            # on jette les flags de continuation
        morph = " ".join(x for x in p[5:] if ":" in x)
        if strip == "0": strip = ""
        if add == "0": add = ""
        try:
            rx = re.compile(cond + "$")
        except re.error:
            rx = None
        sfx[flag].append((strip, add, rx, morph))

# ---------- 2. conversion des etiquettes en masque de bits ----------
NOM,ADJ,VER,INF,PPAS,ADV,DET,PRO,PREP,CONJ,NPR,MAS,FEM,SG,PL,INV,P3SG,P3PL,P1SG,P2SG = (1<<i for i in range(20))

def masque(morph):
    m = 0
    for t in morph.split():
        if   t == "po:nom": m |= NOM
        elif t == "po:adj": m |= ADJ
        elif t in ("po:npr","po:patr","po:prn","po:titr"): m |= NPR
        elif t in ("po:v1","po:v2","po:v3","po:v0"): m |= INF
        elif t == "po:infi": m |= INF
        elif t == "po:ppas": m |= PPAS
        elif t == "po:adv": m |= ADV
        elif t == "po:det": m |= DET
        elif t.startswith("po:pro") or t in ("po:properobj","po:propersuj"): m |= PRO
        elif t == "po:prep": m |= PREP
        elif t == "po:conj": m |= CONJ
        elif t == "is:mas": m |= MAS
        elif t == "is:fem": m |= FEM
        elif t == "is:epi": m |= MAS | FEM
        elif t == "is:sg":  m |= SG
        elif t == "is:pl":  m |= PL
        elif t == "is:inv": m |= INV
        elif t == "po:3sg": m |= VER | P3SG
        elif t == "po:3pl": m |= VER | P3PL
        elif t == "po:1sg": m |= VER | P1SG
        elif t == "po:2sg": m |= VER | P2SG
        elif t in ("po:1pl","po:2pl"): m |= VER
        elif t.startswith("po:s") or t.startswith("po:i") or t.startswith("po:c") \
             or t.startswith("po:f") or t.startswith("po:p"):
            if t == "po:ppas": m |= PPAS
            elif t == "po:infi": m |= INF
            else: m |= VER
    return m

# ---------- 3. depliage ----------
formes = {}
n_entrees = 0
with open(DIC, encoding="utf-8") as f:
    next(f)                                # la premiere ligne est un compteur
    for line in f:
        line = line.rstrip("\n")
        if not line or line.startswith("\t"):
            continue
        n_entrees += 1
        champs = line.split(" ", 1)
        tete = champs[0]
        morph = champs[1] if len(champs) > 1 else ""
        if "/" in tete:
            mot, flags = tete.split("/", 1)
        else:
            mot, flags = tete, ""
        mot = mot.lower()

        base = masque(morph)
        if mot and "'" not in mot and "’" not in mot:
            formes[mot] = formes.get(mot, 0) | base

        # les flags longs font 2 caracteres
        for i in range(0, len(flags) - 1, 2):
            fl = flags[i:i+2]
            for strip, add, rx, m2 in sfx.get(fl, ()):
                if strip and not mot.endswith(strip):
                    continue
                if rx and not rx.search(mot):
                    continue
                nouveau = (mot[:len(mot)-len(strip)] + add if strip else mot + add).lower()
                if not nouveau or "'" in nouveau or "’" in nouveau:
                    continue
                formes[nouveau] = formes.get(nouveau, 0) | base | masque(m2)

print("entrees du .dic :", n_entrees)
print("formes generees :", len(formes))

# ---------- 4. ecriture ----------
with gzip.open("lexique.txt.gz", "wt", encoding="utf-8", compresslevel=9) as out:
    for mot in sorted(formes):
        out.write(f"{mot}\t{formes[mot]:x}\n")
import os
print("taille gz :", round(os.path.getsize("lexique.txt.gz")/1024/1024, 2), "Mo")
