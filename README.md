# O'Grin (Android)

Application mobile Android de messagerie privée et de partage éphémère (**Grin du jour**), développée en **Kotlin** et **Jetpack Compose (Material 3)**.

## Architecture & Technologies

- **UI** : Jetpack Compose, Material Design 3, polices locales *Sora* et *Manrope*, prise en charge Edge-to-Edge et mode clair/sombre/automatique avec couleurs d'accent (*Orange*, *Rose*, *Vert*).
- **Navigation** : Navigation Compose typée (`AuthRoute`, `ChatsRoute`, `ChatDetailRoute`, `GrinsRoute`, `SettingsHomeRoute`, `SettingsDetailRoute`).
- **Persistance locale & hors-ligne** : Room (`OGrinDatabase`) pour les profils, conversations, messages, réactions, vues, instantanés, blocages, Grins du jour et préférences ; DataStore (`SessionPreferencesStore`) pour la session et les surcharges de traduction par discussion.
- **Backend optionnel (Supabase)** : `SupabaseRestClient` se connecte à Supabase Auth, PostgREST, RPC et Storage si `SUPABASE_URL` et `SUPABASE_PUBLISHABLE_KEY` sont configurés dans le panneau **Secrets** (ou `.env`). En l'absence de configuration ou hors ligne, l'application fonctionne localement avec des contacts et discussions de démonstration préchargés.

## Fonctionnalités portées

- **Authentification** : Connexion, création de compte avec validation du nom d'utilisateur (`^[a-zA-Z0-9_]{3,20}$`), réinitialisation du mot de passe.
- **Discussions** : Recherche de discussions et de nouveaux contacts, badges de messages non lus (`99+`), épinglage/archivage/sourdine, file d'envoi hors-ligne automatique, traduction automatique globale ou par conversation, menu d'actions par message (réactions emoji, lecture vocale TTS, suppression pour moi / pour tous, copie), verrouillage des suppressions par l'administrateur, messages éphémères configurables, pièces jointes (galerie, documents jusqu'à 50 Mo, instantanés à vue unique, enregistrement vocal).
- **Grin du jour** : Barre horizontale et grille dédiée, visionneuse plein écran avec progression automatique, réactions animées, réponse privée directe, liste des vues et réactions, compositeur texte (couleurs, stickers) et photo/vidéo, réglages de confidentialité (`contacts`, `except`, `only`).
- **Réglages complets (11 sections)** : Profil + avatar, Compte (e-mail, mot de passe, suppression en 2 étapes), Confidentialité & sécurité (visibilité, éphémères par défaut, blocages, 2FA TOTP), Notifications (permission Android, sonneries, vibrations), Apparence avec aperçu en direct, Discussions et stockage (export/restauration d'archive JSON, fichiers envoyés, auto-téléchargement), Appels (vérification micro/caméra et état explicite des services non connectés), Accessibilité (taille de texte, contraste renforcé, réduction des animations, lecture vocale TTS), Fonctionnalités avancées, Aide et assistance, Déconnexion.

## Configuration

Pour connecter un projet Supabase, renseignez `SUPABASE_URL` et `SUPABASE_PUBLISHABLE_KEY` dans les Secrets du projet (voir `.env.example`).
