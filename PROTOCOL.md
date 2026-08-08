# PROTOCOL.md — Interface entre l'app mobile Mascotte-Navigation et le serveur de navigation

Document de référence destiné au membre de l'équipe en charge du **serveur de navigation**
(FastAPI/Python, cible Jetson Nano Super) et, plus tard, de l'application centralisée
**Planning Routing**. Rédigé le 26/07/2026 à partir du code réel de l'app mobile
(branche `navigation`).

---

## 1. Démarche convenue

1. **Tester l'application mobile actuelle** (branche `navigation`) et produire un
   **rapport de test** — grille fournie en section 2.
2. **Étudier et essayer les deux scénarios** d'intégration (sections 4 et 5) :
   - **Scénario 1** : serveur intact, app adaptée → l'app devient un écran de carte
     mis à jour par le serveur.
   - **Scénario 2** : app intacte, serveur adapté → le serveur reçoit l'état de
     navigation émis par l'app.
3. **Retenir le scénario le plus fiable.**
4. Lors du développement de l'application **Planning Routing** (centralisée, avec
   dispatcheur, OSRM/OSM), réévaluer l'intérêt de déplacer une partie du moteur de
   navigation au niveau central (section 6).

## 2. Grille de test de l'app mobile (étape 1)

Build : voir section 8. Chaque point est à évaluer OK / KO + commentaire.

| # | Test |
|---|---|
| T1 | Au lancement : demande de permission localisation, puis carte centrée sur la position GPS (point bleu) |
| T2 | `Add delivery` : formulaire → toucher la carte → confirmation → livraison créée (statut `planified`) |
| T3 | `Order deliveries` : liste correcte, réordonnancement par glisser vertical, suppression par glisser latéral |
| T4 | `Start navigation` : itinéraire tracé (bleu), widget turn-by-turn (manœuvre, distance, rue, ETA) |
| T5 | En se déplaçant : progression du tracé (gris = parcouru), instructions mises à jour |
| T6 | Sortie de route (>30 m) : recalcul automatique de l'itinéraire |
| T7 | Arrivée (<50 m) : dialogue « Réussie / Échouée », puis enchaînement automatique vers la livraison suivante |
| T8 | Dernière livraison traitée : dialogue « Fin du planning » |
| T9 | `Stop navigation` puis `Start navigation` : reprise vers la livraison en cours depuis la position actuelle |
| T10 | Fermeture/réouverture de l'app : planning et statuts conservés |
| T11 | Menu `Plannings` : historique, rechargement (statuts remis à `planified`), suppression, nouveau planning |

## 3. Socle technique commun aux deux scénarios

Hérité de l'architecture d'origine de l'app (client léger piloté par serveur via
WebSocket). L'implémentation complète et fonctionnelle de ce transport est
consultable dans l'historique git au **commit `dc8d2e1`**
(fichier `websocket/Websocketaudioservice.kt`) — elle a été retirée de la version
actuelle mais peut être réutilisée telle quelle.

- **Une seule connexion WebSocket** par véhicule, ouverte par l'app vers le serveur
  (`ws://<ip-jetson>:<port>/ws` en réseau local véhicule).
- **Messages JSON texte**, toujours avec un champ `"type"`.
- **Reconnexion automatique** côté app : backoff exponentiel 1 s → 2 s → 4 s → 8 s
  → 16 s, plafonné à 30 s ; ping keep-alive toutes les 20 s.
- Encodage des positions : `latitude`/`longitude` en degrés décimaux WGS84.
- **Format d'une livraison (`Trip`)** — champs snake_case, contrat historique :

```json
{"id":"del_1753476512345","name":"Colis 12","client_name":"Jean Dupont",
 "address":"12 rue de la Paix","latitude":36.8412,"longitude":10.1857,
 "status":"planified","package_info":"Fragile"}
```

Statuts possibles : `planified` (défaut) → `succeeded` | `failed`.

## 4. Scénario 2 — App intacte, serveur adapté *(effort app : faible)*

L'app garde son moteur de guidage local (`NavigationService` : progression
turn-by-turn, hors-route >30 m, arrivée <50 m). Le serveur assure : calcul
d'itinéraire, réception de télémétrie, et alimente l'agent conversationnel.

### 4.1 Télémétrie montante `nav_status` (app → serveur)

Émise périodiquement (1 Hz recommandé en réseau local véhicule) pendant la
navigation, et sur chaque changement d'état. C'est la source de vérité de l'agent
conversationnel pour « combien de temps/distance il me reste ? ».

```json
{"type":"nav_status",
 "timestamp":1753476512345,
 "status":"navigating",
 "trip_id":"del_1753476512345",
 "latitude":36.8412,"longitude":10.1857,
 "remaining_distance_m":2340,
 "remaining_time_s":420,
 "current_instruction":"Tournez à droite sur Avenue Habib Bourguiba"}
```

`status` : `idle` (pas de navigation) | `navigating` | `paused` (Stop navigation).
Hors navigation, seuls `timestamp`, `status`, `latitude`, `longitude` sont garantis.

### 4.2 Événements montants (app → serveur)

| Message | Quand |
|---|---|
| `{"type":"arrived","id":"<tripId>"}` | Arrivée détectée (<50 m) |
| `{"type":"delivery_result","id":"<tripId>","status":"succeeded"\|"failed"}` | Réponse du livreur au dialogue d'arrivée |
| `{"type":"planning_done"}` | Dernière livraison du planning traitée |

### 4.3 Calcul d'itinéraire (remplacement d'OpenRouteService)

L'app appelle aujourd'hui l'API openrouteservice.org
(`POST /v2/directions/driving-car/geojson`). Pour rendre le serveur embarqué
**plug-compatible** (zéro modification du moteur de l'app), il doit exposer le
**même contrat**, en HTTP (plus simple, Retrofit déjà en place) :

**Requête** : `POST /v2/directions/driving-car/geojson`
```json
{"coordinates":[[10.1815,36.8065],[10.1857,36.8412]],
 "instructions":true,"language":"en","maneuvers":true}
```
(coordonnées en `[longitude, latitude]`, ordre GeoJSON ; 1er point = origine,
2e = destination)

**Réponse** — GeoJSON FeatureCollection, champs exacts parsés par l'app
(`map/models.kt`) :

```json
{"features":[{
  "geometry":{"type":"LineString","coordinates":[[10.1815,36.8065], "... [lon,lat]"]},
  "properties":{
    "summary":{"distance":5230.4,"duration":612.0},
    "segments":[{"steps":[
      {"instruction":"Head north on Avenue X","name":"Avenue X",
       "distance":230.5,"duration":45.0,"type":11,
       "way_points":[0,12],"exit_number":null,
       "maneuver":{"bearing_before":0,"bearing_after":15,"location":[10.1815,36.8065]}}
    ]}]
  }
}]}
```

Points de vigilance :
- `type` : codes de manœuvre ORS 0-13 (0 gauche, 1 droite, 2/3 serré, 4/5 léger,
  6 tout droit, 7 entrée rond-point [+ `exit_number`], 8 sortie rond-point,
  9 demi-tour, 10 arrivée, 11 départ, 12/13 rester gauche/droite).
- `way_points` : indices [début, fin] du step dans `geometry.coordinates` —
  **essentiel**, le guidage s'appuie dessus.
- `name` : nom de rue, `"-"` si inconnu.
- OSRM ne produit pas nativement ce format : prévoir une couche de conversion
  OSRM → format ORS dans FastAPI.

### 4.4 Distribution des plannings (optionnel, déjà supporté par l'app)

Le mécanisme historique de réception d'un planning poussé par le serveur est
conservé dans l'app (`TripService.parseTripsNotification`) :

```json
{"type":"notification","notification_type":"trips_list","data":{
  "driver_serial":"001",
  "trips":[ { "...": "format Trip section 3" } ]}}
```

C'est le message que l'application Planning Routing réutilisera pour pousser les
plannings du dispatcheur vers les véhicules.

## 5. Scénario 1 — Serveur intact, app adaptée *(effort app : important)*

L'app est réduite à une vue : elle streame sa position GPS en montée (le capteur
GPS est dans le téléphone/terminal) et affiche ce que le serveur dicte en descente.
Le moteur `NavigationService` de l'app est débranché ; tout le guidage (progression,
hors-route, arrivée) est recalculé par le serveur à chaque position.

Messages descendants minimaux à spécifier par le serveur (proposition) :

| Message | Effet côté app |
|---|---|
| `{"type":"draw_route","coordinates":[[lon,lat],...]}` | Trace l'itinéraire |
| `{"type":"nav_instruction","maneuver_type":1,"distance_m":120,"street":"...","eta":"12 min","exit_number":null}` | Met à jour le widget turn-by-turn |
| `{"type":"route_progress","done_until":[lon,lat]}` | Avance le tracé gris/bleu |
| `{"type":"arrived","trip_id":"..."}` | Déclenche le dialogue Réussie/Échouée |
| `{"type":"show_marker","latitude":..,"longitude":..}` | Marqueur destination |

Montée : positions GPS à 1 Hz (`{"type":"gps","latitude":..,"longitude":..}`),
réponses du livreur (`delivery_result`), commandes des menus (Start/Stop).

Risques à évaluer dans le rapport : comportement au redémarrage de la Jetson en
cours de tournée, latence perçue des instructions, complexité de la reprise d'état.

## 6. Scénario 3 (plus tard) — Centralisation dans Planning Routing

Lors du développement de l'application centralisée (dispatcheur, plannings de tous
les livreurs, OSRM/OSM), réévaluer quelle partie du serveur de navigation migre au
niveau central. Grille de lecture recommandée :

| Fonction | Emplacement recommandé |
|---|---|
| Création/distribution des plannings | Central (message `trips_list`, section 4.4) |
| Calcul d'itinéraires | Central ou embarqué (hors-ligne) |
| Guidage turn-by-turn | App mobile (temps réel, survit aux coupures 4G) |
| Supervision flotte / agent conversationnel | Central / embarqué — nourris par `nav_status` |

Le protocole app ↔ serveur est **identique** que le serveur soit embarqué (Jetson)
ou central : seule l'URL de connexion change. Attention en centralisé : la liaison
devient 4G (zones blanches) et le serveur devient point de défaillance unique pour
toute la flotte — d'où la recommandation de garder le guidage dans l'app.

## 7. Prérequis d'autonomie complète du véhicule (les deux scénarios)

- **Fond de carte** : l'app charge aujourd'hui ses tuiles depuis internet
  (`https://tiles.openfreemap.org/styles/liberty`). Pour un véhicule 100 % hors
  ligne, le serveur embarqué devra aussi servir un style/tuiles vectorielles
  (ex. tileserver-gl + MBTiles de la zone) ; l'URL de style est changeable en un
  point unique (`map/MapLibreService.applyStyle`).
- **GPS** : l'app utilise le GPS du téléphone (fallback automatique), ou le modem
  SIM7600 sur le terminal rooté d'origine. Positions filtrées à 40 m de précision.

## 8. Compiler et tester l'app (pour le rapport de test)

```powershell
git clone <repo> ; git checkout navigation
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat installDebug     # téléphone branché, débogage USB activé
```

Documentation générale de l'app : `CLAUDE.md`. Historique complet du protocole
d'origine (vocal + Fleet, retiré depuis) : commit `dc8d2e1`.
