# Miou

Jeu Android native en paysage inspiré du jeu du dinosaure de Chrome. Incarnez un chat roux qui court dans un jardin, saute par-dessus les buissons et les clôtures, et évite les pigeons.

## Fonctionnalités

- Chat roux pixel art avec cycle de marche animé, buissons, clôtures et pigeons volants redessinés dans l’application.
- Décor de jardin avec herbe, haies, arbres et fleurs pixel art à cinq pétales.
- Feux d’artifice sonores lors d’un nouveau record.
- Mode paysage avec une interface adaptative.
- Distance parcourue et record affichés en haut de l’écran.
- Record conservé localement avec `SharedPreferences`.
- Difficulté progressive : vitesse, fréquence des obstacles et pigeons.
- Saut au toucher et baissement en glissant vers le bas.
- Icône de tête de chat minimaliste en pixel art, y compris pour les icônes adaptatives Android 8+.
- Buissons parfois plus grands à mesure que la difficulté augmente.

## Commandes

- **Toucher** : commencer, sauter ou rejouer.
- **Glisser vers le bas** : rester baissé pendant le geste pour passer sous un pigeon bas.

## Compiler

Prérequis : JDK 17 et Android SDK 35.

```bash
./gradlew assembleDebug
```

L’APK de debug est généré dans `app/build/outputs/apk/debug/`.

## Tester

```bash
./gradlew testDebugUnitTest
```

Le projet ne nécessite aucune permission ni service réseau.
