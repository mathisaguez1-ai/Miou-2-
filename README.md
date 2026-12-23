# Miou Runner

Jeu Android native inspiré du jeu du dinosaure de Chrome. Incarnez un chat roux qui court, saute par-dessus les buissons et évite les pigeons.

## Fonctionnalités

- Chat roux animé, buissons et pigeons volants dessinés dans l’application.
- Distance parcourue et record affichés en haut de l’écran.
- Record conservé localement avec `SharedPreferences`.
- Difficulté progressive : vitesse, fréquence des obstacles et pigeons.
- Saut au toucher et baissement en glissant vers le bas.
- Icône de tête de chat, y compris pour les icônes adaptatives Android 8+.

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
