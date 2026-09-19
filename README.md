# Only Navigation App — Navigation de livraisons (Android)

Application Android (Kotlin) pour chauffeurs-livreurs : gestion locale d'un **planning de
livraisons** et **navigation turn-by-turn** vers chaque livraison, pilotée par un **serveur
de navigation** (FastAPI/Python) via une connexion **WebSocket** persistante. Le calcul
d'itinéraire, le guidage pas-à-pas et la détection d'arrivée sont effectués côté serveur ;
l'app envoie sa position GPS en temps réel et affiche les instructions reçues.

| Document | Contenu |
|---|---|
| `README.md` (ce fichier) | Vue d'ensemble, compiler, exécuter, tester |
| `CLAUDE.md` | Documentation complète de l'application (architecture, décisions) |
| `PROTOCOL.md` | Référence du protocole WebSocket : formats des messages échangés avec le serveur |

## Fonctionnalités

- Carte MapLibre plein écran centrée sur la position GPS (modem SIM7600 embarqué en
  priorité, **fallback automatique sur le GPS du téléphone**, aucun root nécessaire pour
  tester)
- **Connexion WebSocket persistante** au serveur de navigation (`ws://<host>:8000/ws/navigation`,
  configurable dans `Constants.kt`), avec reconnexion automatique et backoff exponentiel
- Menu bas : **Add delivery** (formulaire + position choisie en touchant la carte),
  **Order deliveries** (réordonnancement drag & drop, suppression par glisser latéral),
  **Start navigation**, **Stop navigation** (pause/reprise), **Plannings** (historique,
  rechargement, suppression)
- Planning des livraisons géré et persisté localement (JSON, survit au redémarrage) puis
  **synchronisé avec le serveur** à la connexion et à chaque ajout de livraison
  (`AddDestinationMessage`, `ClearDestinationsMessage`)
- Position GPS envoyée en continu au serveur (`GpsUpdateMessage`) ; en retour, l'app reçoit
  et affiche : itinéraire (`RouteResponse`), guidage turn-by-turn (`NavigationUpdateResponse` :
  manœuvre, distance, rue, ETA), recalcul hors-route (`RouteRecalculatedResponse`), arrivée
  (`ArrivalResponse`) et fin de planning (`tour_complete`)
- Statuts : `planified` → `succeeded` | `failed`, synchronisés entre l'app et le serveur

## Architecture (résumé)

```
MainActivity  <──WebSocket──>  Serveur de navigation (FastAPI/Python)
     │                              │
     ├─ LocationProvider            ├─ Calcul d'itinéraire
     │  (SIM7600 → fallback GPS)    ├─ Guidage turn-by-turn
     ├─ PlanningManager / Trip      ├─ Recalcul hors-route
     │  (planning local JSON)       └─ Détection d'arrivée
     └─ NavigationWebSocketClient
        (reconnexion auto, backoff)
```

`Constants.SERVER_WS_URL` pointe par défaut vers `ws://10.0.2.2:8000/ws/navigation` —
`10.0.2.2` est l'adresse spéciale de l'émulateur Android pour joindre le `localhost` de la
machine hôte. **Sur un appareil physique, remplacer cette adresse par l'IP réelle du
serveur** dans `app/src/main/java/com/example/osm_map/map/Constants.kt`.

## 1. Compiler

### Prérequis

- **Android Studio** (Flamingo ou +) — ou à défaut un JDK 17+ et le SDK Android (API 36)
- Un **téléphone Android** (API 24 minimum) avec le **débogage USB activé**
  (Paramètres → À propos → taper 7 fois sur « Numéro de build » → Options développeur
  → Débogage USB)
- Une connexion internet/réseau **sur le téléphone**, capable de joindre le serveur de
  navigation (fond de carte + WebSocket)
- Le **serveur de navigation** (FastAPI) démarré et accessible à l'adresse configurée dans
  `Constants.kt`

### Ouvrir dans Android Studio (recommandé)

Ouvrir le dossier du projet, laisser la synchronisation Gradle se terminer, ajuster
`SERVER_WS_URL` dans `Constants.kt` si besoin, puis Run ▶ sur l'appareil connecté.

### Compilation en ligne de commande (alternative)

Windows (PowerShell) :
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'   # JDK embarqué d'Android Studio
.\gradlew.bat assembleDebug          # compile → app/build/outputs/apk/debug/app-debug.apk
```

Linux / macOS :
```bash
export JAVA_HOME=/opt/android-studio/jbr    # ou tout JDK 17+
./gradlew assembleDebug
```

Si le SDK n'est pas trouvé : créer `local.properties` à la racine avec
`sdk.dir=<chemin du SDK Android>` (Android Studio le fait automatiquement à l'ouverture
du projet).

## 2. Exécuter

**Le serveur de navigation doit tourner avant de lancer l'app**, sinon celle-ci reste en
boucle de reconnexion (toast « Connexion serveur perdue — Reconnexion... »).

```powershell
adb devices                          # vérifier que le téléphone est listé "device"
.\gradlew.bat installDebug           # compile + installe sur l'appareil connecté
adb shell monkey -p com.example.osm_map -c android.intent.category.LAUNCHER 1   # lancer
```

Au premier lancement, **accepter la permission de localisation** (« Lorsque l'app est
utilisée »). La carte doit se centrer sur votre position (point bleu) en quelques secondes,
et un toast « Connecté au serveur de navigation » doit apparaître une fois le WebSocket
établi.

Logs utiles pendant les tests :
```powershell
adb logcat -s MAIN:D NavWSClient:D LocationProvider:D AndroidRuntime:E
```
(`MAIN` = événements applicatifs, `NavWSClient` = connexion/reconnexion WebSocket et
messages échangés, `LocationProvider` = source GPS.)

## 3. Tester (scénario complet pas à pas)

Astuce de test sans se déplacer : placer une livraison **à moins de 50 m de sa position**
fait apparaître immédiatement le dialogue d'arrivée — parfait pour valider le cycle
complet depuis un bureau.

1. **Lancer le serveur de navigation** et vérifier qu'il est joignable depuis le téléphone.
2. **Créer un planning** : rien à faire, un planning courant existe toujours.
   Menu `Plannings` → « ➕ Nouveau planning » pour repartir de zéro.
3. **Ajouter des livraisons** : `Add delivery` → remplir le formulaire (nom du colis
   obligatoire) → « Choisir la position sur la carte » → toucher la carte → « Ajouter »
   (envoyée au serveur immédiatement si connecté). Répéter pour 2-3 livraisons.
4. **Ordonner** : `Order deliveries` → maintenir une ligne et glisser verticalement pour
   réordonner ; glisser latéralement pour supprimer (confirmation).
5. **Naviguer** : `Start navigation` → le serveur calcule et renvoie l'itinéraire, tracé en
   bleu vers la 1ʳᵉ livraison `planified`, le widget turn-by-turn s'affiche (manœuvre,
   distance, rue, ETA). En se déplaçant : la position GPS est envoyée en continu au
   serveur, qui renvoie les mises à jour de guidage et déclenche un recalcul si écart au
   tracé.
6. **Arrivée** : le serveur détecte l'arrivée et déclenche le dialogue « Livraison
   réussie / échouée » → réponse envoyée au serveur → navigation automatique vers la
   suivante → après la dernière, dialogue « Fin du planning ».
7. **Pause/reprise** : `Stop navigation` (guidage masqué, planning conservé) puis
   `Start navigation` (reprise vers la livraison en cours).
8. **Persistance** : fermer complètement l'app, la rouvrir → planning et statuts locaux
   intacts ; la synchronisation avec le serveur reprend à la reconnexion.

Note : le format exact des messages WebSocket (`gps_update`, `add_destination`,
`start_navigation`, `route`, `navigation_update`, etc.) est détaillé dans `PROTOCOL.md`.
