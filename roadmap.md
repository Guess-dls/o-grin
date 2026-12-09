# Paramètres O'Grin
## Configuration Vercel et OneSignal
- [x] Fournir un modèle `.env.example` sans valeurs privées et distinguer les variables publiques des secrets serveur.
- [ ] Appliquer la RPC Outbox et le schéma OneSignal uniquement après autorisation explicite.
- [ ] Renseigner les identifiants OneSignal dans Vercel et valider le traitement après déploiement.

## Badges numériques natifs
- [x] Synchroniser les totaux fiables, les lectures/suppressions et le worker Push sans doublons.
- [x] Vérifier les règles et le parcours connecté entre deux comptes temporaires ; tests automatisés réussis et limites documentées.
- [ ] Vérifier la réception Push et le badge de la PWA installée sur iPhone/Android : appareils physiques et publication nécessaires.

- [x] Pages dédiées, recherche, navigation et profil connecté.
- [x] Préférences privées synchronisées et apparence/accessibilité appliquées.
- [x] Compte, confirmations et déconnexion globale.
- [x] Confidentialité, blocages, messages éphémères et discussions organisées.
- [x] Stockage, export et restauration d'archives personnelles.
- [x] Notifications disponibles, traduction et permissions navigateur.
- [x] Aide, signalements et limitations explicites des services absents.
- [x] Tests de règles, parcours connecté mobile/ordinateur et documentation.

## Interface
- [x] Barre du bas en icônes seules (noms conservés pour les lecteurs d'écran), mégaphone à la place de l'étoile pour les Grins.
- [ ] Texte retiré de tous les boutons à icône : mots gardés là où l'icône ne suffit pas (supprimer un message, lignes de réglages, installation).
- [x] Thème clair/sombre cohérent sur tous les écrans, fenêtres et contrôles, sans modifier les couleurs de contenu choisies par les utilisateurs ; ajout et lecture des Grins vérifiés dans les deux modes.


## Non livrable sans services ou travail complémentaire
- [ ] Appels audio/vidéo, historique et sonneries : service d’appels, signalisation et TURN absents.
- [x] Notifications application fermée : abonnements privés, envoi chiffré et traitement sécurisé chaque minute.
- [ ] Réception réelle d’une notification application fermée : à valider après publication sur un navigateur compatible ; abonnement non disponible dans le navigateur de test automatisé.
- [ ] Conditions et politique : documents officiels et identité du responsable à fournir.
- [ ] PIN/biométrie, sessions individuelles, multi-comptes, suspension temporaire, édition et épinglage de messages, compression et transcription : implémentations supplémentaires non réalisées, options marquées indisponibles.

## Vérification
- 11 catégories ouvertes avec une session réelle, sans erreurs navigateur ni débordement à 431 px.
- Thème relu après rechargement et synchronisé dans une seconde page.
- Archive de 3 messages exportée, restaurée et relue dans l’interface.
- Double confirmation contrôlée sans supprimer le compte réel.
- MFA et suppression définitive non exercées sur le compte réel ; les formulaires et protections sont intégrés.

## SEO et partages
- [x] Carte Open Graph 1200×630 créée à partir du visuel fourni et intégrée à l’accueil.
- [x] Description, titre, URL canonique et métadonnées Twitter sur https://ogrin2.lovable.app.
- [x] Sitemap limité à l’accueil public, pages privées en noindex et directive robots.txt.
- [x] Sitemap et carte servis en HTTP 200, métadonnées relues et 30 tests réussis ; correction du diagnostic enregistrée.

## Transformation PWA
- [x] Compteurs exacts de messages non lus dans les discussions, la navigation et l’icône installée lorsque le navigateur le permet ; deux messages reçus puis badges effacés à la lecture, vérifiés entre deux comptes.
- [x] Manifest, icônes officielles, lancement autonome et écran de démarrage.
- [x] Fenêtre d’installation automatique, instructions iPhone et report de sept jours.
- [x] Rouvrir les pages chats et Grins sans réseau depuis une enveloppe publique non personnalisée.
- [x] Copies privées par compte des discussions et Grins déjà chargés, médias compris, effacées à la déconnexion.
- [x] Consultation hors ligne et file de messages texte avec envoi automatique au retour du réseau, sans doublons.
- [x] 24 tests de règles et parcours mobile réel : lecture hors ligne, Grin ouvert, envoi unique et effacement à la déconnexion.
- [ ] Réouverture de l’application installée hors ligne à valider après publication ; la prévisualisation refuse volontairement le worker.
