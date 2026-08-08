# Mascotte Navigation — Application Android de navigation de livraisons

## Vue d'ensemble

Application Android (Kotlin, package `com.example.osm_map`) pour chauffeurs-livreurs :
gestion locale d'un **planning de livraisons** et **navigation turn-by-turn** vers chaque
livraison, entièrement autonome (aucun serveur requis dans cette version). Issue de la
transformation de l'ancienne app à assistant vocal (mission juillet 2026, historique en fin
de document) : le vocal/serveur a été retiré, **le moteur de navigation d'origine a été
conservé tel quel** (contrainte forte — des mois de travail, ne jamais le modifier).

Prochaine étape (hors de ce dépôt) : intégration avec un **serveur de navigation** FastAPI
(Jetson Nano Super) puis une application centralisée **Planning Routing** — l'interface à
respecter est spécifiée dans **`PROTOCOL.md`**.

## Fonctionnement

1. **Démarrage** : `MainActivity` (launcher, verrouillée portrait) affiche la carte MapLibre
   centrée sur la position GPS. Un planning courant existe toujours (créé vide au premier
   lancement, rechargé ensuite).
2. **Menu bas** (5 actions) :
   - **Add delivery** : formulaire (nom du colis obligatoire, client, adresse, info colis)
     puis placement **en touchant la carte** (confirmation Ajouter/Repositionner/Annuler).
     Id auto-généré, statut initial `planified`, sauvegarde immédiate.
   - **Order deliveries** : liste réordonnable (glisser vertical) ; suppression d'une
     livraison par glisser latéral + confirmation.
   - **Start navigation** : navigue vers la première livraison `planified` dans l'ordre.
     Si une navigation est déjà active : réaffiche l'itinéraire courant (récupération).
   - **Stop navigation** : pause (planning conservé) ; Start reprend vers la livraison en
     cours avec recalcul depuis la position actuelle.
   - **Plannings** : historique des plannings ; Charger (statuts remis à `planified`),
     Supprimer (confirmation ; si courant → nouveau planning vide), Nouveau planning.
3. **Cycle de navigation** : à l'approche (<50 m), dialogue non annulable
   « Livraison réussie / échouée » → statut `succeeded`/`failed` → enchaînement automatique
   vers la suivante → après la dernière, dialogue « Fin du planning ».
4. **Statuts** : `planified` (défaut) → `succeeded` | `failed`. Pas d'état intermédiaire.
5. **Persistance** : un fichier JSON par planning dans `filesDir/plannings/`
   (champs snake_case identiques au protocole historique) ; sauvegarde à chaque mutation ;
   id du planning courant en SharedPreferences ; tout survit au redémarrage.

## Architecture (`app/src/main/java/com/example/osm_map/`)

| Fichier | Rôle | Statut |
|---|---|---|
| `MainActivity.kt` | Orchestration : carte, menu bas, cycle du planning, dialogues | Évolutif |
| `planning/PlanningManager.kt` | Lien TripService ↔ persistance, auto-sauvegarde, nextPlanified | Évolutif |
| `planning/PlanningStore.kt` | JSON en stockage interne, historique des plannings | Évolutif |
| `planning/DeliveryStatus.kt` | Constantes `planified`/`succeeded`/`failed` | Évolutif |
| `ui/OrderDeliveriesActivity.kt` | Liste drag & drop + suppression (layout `item_trip`) | Évolutif |
| `gps/LocationProvider.kt` | **Wrapper** GPS : matériel SIM7600 prioritaire s'il émet, sinon GPS Android (fused, 1 s) ; filtre précision >40 m sur le fallback | Évolutif |
| `websocket/data/Trip.kt`, `Trip_service.kt` | Modèle livraison + store mémoire ; `parseTripsNotification` conservé pour la future réception de plannings poussés (PROTOCOL.md §4.4) | Évolutif |
| `map/NavigationService.kt` | Guidage : progression steps, hors-route >30 m, arrivée <50 m, ETA | **⛔ Intouchable** |
| `map/MapLibreService.kt` | Carte (style OpenFreeMap Liberty), tracé bicolore, marqueurs, caméra | **⛔ Intouchable** |
| `map/OpenRouteService*.kt`, `RetrofitClient.kt`, `models.kt` | Itinéraires openrouteservice.org (clé dans `map/Constants.kt`) — format documenté dans PROTOCOL.md §4.3 | **⛔ Intouchable** |
| `ui/NavigationWidget.kt` | Widget turn-by-turn (manœuvre, distance, rue, ETA, sortie rond-point) | **⛔ Intouchable** |
| `gps/GpsManager.kt`, `gps/shell_service.kt` | GPS matériel SIM7600 (AT, `/dev/ttyAML6`, appareil rooté) | **⛔ Intouchable** |

**Règle** : les fichiers ⛔ sont réutilisés tels quels ; toute évolution passe par
l'orchestration (`MainActivity`, écrans) ou par des wrappers (ex. `LocationProvider`).

## Garde-fous spécifiques (appris pendant les tests sur téléphone)

- **Orientation verrouillée portrait** (`MainActivity`) : la rotation détruisait/recréait
  l'activité en pleine navigation (perte tracé/guidage/marqueurs).
- **Filtre GPS** : positions Android de précision >40 m ignorées (sauts WiFi/réseau indoor
  → fausses détections hors-route) ; le GPS matériel n'est jamais filtré.
- **Anti-rafale** : recalcul hors-route limité à 1 toutes les 5 s (quota ORS).
- Le toucher sur la carte ne sert **qu'au** placement d'une livraison en cours d'ajout ;
  la navigation ne se lance **que** via Start navigation (l'appui long historique a été retiré).

## Build & exécution

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat installDebug        # compile + installe sur l'appareil adb connecté
adb shell monkey -p com.example.osm_map -c android.intent.category.LAUNCHER 1   # lancer
# Logs utiles : adb logcat -s NAV:D NAV_END:D MAIN:D LocationProvider:D ORS:E
```

Permissions : INTERNET + localisation uniquement. Dépendances principales : MapLibre,
Retrofit/OkHttp, play-services-location, Material, RecyclerView.

## Documents liés

- **`PROTOCOL.md`** — interface app ↔ serveur de navigation (démarche de test, scénarios 1/2/3,
  spec `nav_status`, contrat d'itinéraire compatible ORS, format `Trip`). Référence pour le
  membre backend.
- Implémentation WebSocket complète d'origine (transport, reconnexion, routage JSON) :
  **commit `dc8d2e1`** dans l'historique git.

## Workflow git

Branche de travail : `main` (la branche `navigation` a été fusionnée puis supprimée le
26/07/2026, mission terminée). Chaque avancement est commité avec un message décrivant
précisément ce qui a été fait. Pas de push sans demande explicite.

---

# Historique de la mission « navigation manuelle » (juillet 2026)

Transformation validée avec Marouane le 25/07/2026 : condamnation de l'assistant
vocal/serveur, conservation intégrale de la navigation, pilotage par UI locale.
Réalisée en 7 étapes (un commit chacune) + corrections issues de 3 sessions de test
sur téléphone (Xiaomi M2101K7BG, Android 11).

## Journal des décisions

- 25/07/2026 — Branche `navigation` créée ; chaque avancement commité avec message descriptif.
- 25/07/2026 — Raisons d'échec abandonnées : le dialogue ne propose que Réussie/Échouée.
- 25/07/2026 — Code vocal débranché puis (26/07) supprimé après validation ; référence : `dc8d2e1`.
- 25/07/2026 — Statuts nommés `planified`/`succeeded`/`failed` (remplacent pending/delivered/failed).
- 25/07/2026 — Rechargement d'un planning ⇒ remise à `planified` de tous les statuts.
- 25/07/2026 — **Contrainte forte** : moteur de navigation réutilisé tel quel, sans modification ;
  évolutions par orchestration et wrappers uniquement.
- 25/07/2026 — Test 1 : appui long (navigation manuelle vers un point) supprimé — il déclenchait
  la navigation pendant le placement d'une livraison. Ajout suppression de plannings (menu) et
  de livraisons (glisser latéral).
- 26/07/2026 — Test 2/3 : « tout disparaît quand on bouge le téléphone » — cause prouvée par
  logcat : rotation → recréation de `MainActivity` (10 recréations, même PID). Correctif :
  portrait verrouillé. Ajouts préventifs : filtre GPS >40 m, recalcul limité à 1/5 s.
  Contre-test logcat OK : 1 seul démarrage, navigation stable.
- 26/07/2026 — Objectif révélé : remise de cette version au membre backend (serveur de
  navigation FastAPI sur Jetson Nano Super, encapsulant OSRM/OSM ; agent conversationnel
  nécessitant l'état de navigation). Démarche convenue : ① rapport de test de l'app (grille
  PROTOCOL.md §2) → ② étude/essai des scénarios 1 (serveur intact, app = écran) et
  2 (app intacte, serveur reçoit `nav_status`) → ③ retenir le plus fiable → ④ réévaluer une
  centralisation partielle lors du développement de l'app Planning Routing (dispatcheur).
- 26/07/2026 — Suppression définitive : 9 fichiers Kotlin du vocal (1 172 lignes), 3 layouts,
  7 assets Lottie (514 Ko), 12 permissions/features du manifest, 8 dépendances Gradle,
  62 fichiers résiduels `main.worktrees`, `KOTLIN_VOICE_AUTH.md`. `parseTripsNotification`
  conservé volontairement (réutilisation prévue par Planning Routing).
