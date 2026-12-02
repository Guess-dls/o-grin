export type Json =
  | string
  | number
  | boolean
  | null
  | { [key: string]: Json | undefined }
  | Json[]

export type Database = {
  // Allows to automatically instantiate createClient with right options
  // instead of createClient<Database, { PostgrestVersion: 'XX' }>(URL, KEY)
  __InternalSupabase: {
    PostgrestVersion: "14.18"
  }
  public: {
    Tables: {
      account_details: {
        Row: {
          bio: string
          first_name: string
          last_name: string
          phone: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          bio?: string
          first_name?: string
          last_name?: string
          phone?: string
          user_id: string
        }
        Update: {
          bio?: string
          first_name?: string
          last_name?: string
          phone?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "account_details_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: true
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      conversation_members: {
        Row: {
          conversation_id: string
          is_admin: boolean
          last_read_at: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          conversation_id: string
          is_admin?: boolean
          last_read_at?: string
          user_id: string
        }
        Update: {
          conversation_id?: string
          is_admin?: boolean
          last_read_at?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "conversation_members_conversation_id_fkey"
            columns: ["conversation_id"]
            isOneToOne: false
            referencedRelation: "conversations"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "conversation_members_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      conversation_preferences: {
        Row: {
          archived: boolean
          conversation_id: string
          muted: boolean
          pinned: boolean
          user_id: string
        }
        ComputedFields: never
        Insert: {
          archived?: boolean
          conversation_id: string
          muted?: boolean
          pinned?: boolean
          user_id: string
        }
        Update: {
          archived?: boolean
          conversation_id?: string
          muted?: boolean
          pinned?: boolean
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "conversation_preferences_conversation_id_fkey"
            columns: ["conversation_id"]
            isOneToOne: false
            referencedRelation: "conversations"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "conversation_preferences_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      conversations: {
        Row: {
          created_at: string
          disappear_seconds: number
          id: string
          is_group: boolean
          last_message_at: string
          messages_locked: boolean
        }
        ComputedFields: never
        Insert: {
          created_at?: string
          disappear_seconds?: number
          id?: string
          is_group?: boolean
          last_message_at?: string
          messages_locked?: boolean
        }
        Update: {
          created_at?: string
          disappear_seconds?: number
          id?: string
          is_group?: boolean
          last_message_at?: string
          messages_locked?: boolean
        }
        Relationships: []
      }
      daily_grins: {
        Row: {
          author_id: string
          bg: string
          body: string
          created_at: string
          expires_at: string
          id: string
          kind: string
          media_path: string | null
          text_color: string
        }
        ComputedFields: never
        Insert: {
          author_id: string
          bg?: string
          body?: string
          created_at?: string
          expires_at?: string
          id?: string
          kind: string
          media_path?: string | null
          text_color?: string
        }
        Update: {
          author_id?: string
          bg?: string
          body?: string
          created_at?: string
          expires_at?: string
          id?: string
          kind?: string
          media_path?: string | null
          text_color?: string
        }
        Relationships: [
          {
            foreignKeyName: "daily_grins_author_id_fkey"
            columns: ["author_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      grin_privacy: {
        Row: {
          mode: string
          updated_at: string
          user_id: string
          user_ids: string[]
        }
        ComputedFields: never
        Insert: {
          mode?: string
          updated_at?: string
          user_id: string
          user_ids?: string[]
        }
        Update: {
          mode?: string
          updated_at?: string
          user_id?: string
          user_ids?: string[]
        }
        Relationships: [
          {
            foreignKeyName: "grin_privacy_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: true
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      grin_reactions: {
        Row: {
          created_at: string
          emoji: string
          grin_id: string
          id: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          created_at?: string
          emoji: string
          grin_id: string
          id?: string
          user_id: string
        }
        Update: {
          created_at?: string
          emoji?: string
          grin_id?: string
          id?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "grin_reactions_grin_id_fkey"
            columns: ["grin_id"]
            isOneToOne: false
            referencedRelation: "daily_grins"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "grin_reactions_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      grin_views: {
        Row: {
          grin_id: string
          viewed_at: string
          viewer_id: string
        }
        ComputedFields: never
        Insert: {
          grin_id: string
          viewed_at?: string
          viewer_id: string
        }
        Update: {
          grin_id?: string
          viewed_at?: string
          viewer_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "grin_views_grin_id_fkey"
            columns: ["grin_id"]
            isOneToOne: false
            referencedRelation: "daily_grins"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "grin_views_viewer_id_fkey"
            columns: ["viewer_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      message_hidden: {
        Row: {
          hidden_at: string
          message_id: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          hidden_at?: string
          message_id: string
          user_id: string
        }
        Update: {
          hidden_at?: string
          message_id?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "message_hidden_message_id_fkey"
            columns: ["message_id"]
            isOneToOne: false
            referencedRelation: "messages"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "message_hidden_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      message_reactions: {
        Row: {
          created_at: string
          emoji: string
          message_id: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          created_at?: string
          emoji: string
          message_id: string
          user_id: string
        }
        Update: {
          created_at?: string
          emoji?: string
          message_id?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "message_reactions_message_id_fkey"
            columns: ["message_id"]
            isOneToOne: false
            referencedRelation: "messages"
            referencedColumns: ["id"]
          },
        ]
      }
      message_views: {
        Row: {
          message_id: string
          user_id: string
          viewed_at: string
        }
        ComputedFields: never
        Insert: {
          message_id: string
          user_id: string
          viewed_at?: string
        }
        Update: {
          message_id?: string
          user_id?: string
          viewed_at?: string
        }
        Relationships: [
          {
            foreignKeyName: "message_views_message_id_fkey"
            columns: ["message_id"]
            isOneToOne: false
            referencedRelation: "messages"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "message_views_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      messages: {
        Row: {
          attachment_kind: string | null
          attachment_name: string | null
          attachment_path: string | null
          attachment_size: number | null
          body: string
          client_id: string
          conversation_id: string
          created_at: string
          deleted_at: string | null
          expires_at: string | null
          id: string
          kind: string
          sender_id: string
          view_once: boolean
        }
        ComputedFields: never
        Insert: {
          attachment_kind?: string | null
          attachment_name?: string | null
          attachment_path?: string | null
          attachment_size?: number | null
          body?: string
          client_id: string
          conversation_id: string
          created_at?: string
          deleted_at?: string | null
          expires_at?: string | null
          id?: string
          kind?: string
          sender_id: string
          view_once?: boolean
        }
        Update: {
          attachment_kind?: string | null
          attachment_name?: string | null
          attachment_path?: string | null
          attachment_size?: number | null
          body?: string
          client_id?: string
          conversation_id?: string
          created_at?: string
          deleted_at?: string | null
          expires_at?: string | null
          id?: string
          kind?: string
          sender_id?: string
          view_once?: boolean
        }
        Relationships: [
          {
            foreignKeyName: "messages_conversation_id_fkey"
            columns: ["conversation_id"]
            isOneToOne: false
            referencedRelation: "conversations"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "messages_sender_id_fkey"
            columns: ["sender_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      notification_badge_state: {
        Row: {
          counts: NonNullable<Json>
          next_expiry: string | null
          revision: number
          total: number
          user_id: string
        }
        ComputedFields: never
        Insert: {
          counts?: NonNullable<Json>
          next_expiry?: string | null
          revision?: number
          total?: number
          user_id: string
        }
        Update: {
          counts?: NonNullable<Json>
          next_expiry?: string | null
          revision?: number
          total?: number
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "notification_badge_state_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: true
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      notification_reads: {
        Row: {
          conversation_id: string
          read_at: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          conversation_id: string
          read_at?: string
          user_id: string
        }
        Update: {
          conversation_id?: string
          read_at?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "notification_reads_conversation_id_fkey"
            columns: ["conversation_id"]
            isOneToOne: false
            referencedRelation: "conversations"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "notification_reads_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      personal_archives: {
        Row: {
          archive: NonNullable<Json>
          updated_at: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          archive: NonNullable<Json>
          updated_at?: string
          user_id: string
        }
        Update: {
          archive?: NonNullable<Json>
          updated_at?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "personal_archives_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: true
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      profiles: {
        Row: {
          avatar_url: string | null
          created_at: string
          display_name: string
          id: string
          username: string
        }
        ComputedFields: never
        Insert: {
          avatar_url?: string | null
          created_at?: string
          display_name?: string
          id: string
          username: string
        }
        Update: {
          avatar_url?: string | null
          created_at?: string
          display_name?: string
          id?: string
          username?: string
        }
        Relationships: []
      }
      push_deliveries: {
        Row: {
          attempts: number
          available_at: string
          delivered_at: string | null
          id: string
          message_id: string
          subscription_id: string
        }
        ComputedFields: never
        Insert: {
          attempts?: number
          available_at?: string
          delivered_at?: string | null
          id?: string
          message_id: string
          subscription_id: string
        }
        Update: {
          attempts?: number
          available_at?: string
          delivered_at?: string | null
          id?: string
          message_id?: string
          subscription_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "push_deliveries_message_id_fkey"
            columns: ["message_id"]
            isOneToOne: false
            referencedRelation: "messages"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "push_deliveries_subscription_id_fkey"
            columns: ["subscription_id"]
            isOneToOne: false
            referencedRelation: "push_subscriptions"
            referencedColumns: ["id"]
          },
        ]
      }
      push_subscriptions: {
        Row: {
          auth: string
          badge_attempt_revision: number
          badge_attempts: number
          badge_available_at: string
          badge_revision: number
          created_at: string
          endpoint: string
          id: string
          p256dh: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          auth: string
          badge_attempt_revision?: number
          badge_attempts?: number
          badge_available_at?: string
          badge_revision?: number
          created_at?: string
          endpoint: string
          id?: string
          p256dh: string
          user_id: string
        }
        Update: {
          auth?: string
          badge_attempt_revision?: number
          badge_attempts?: number
          badge_available_at?: string
          badge_revision?: number
          created_at?: string
          endpoint?: string
          id?: string
          p256dh?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "push_subscriptions_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      support_requests: {
        Row: {
          created_at: string
          details: string
          id: string
          subject: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          created_at?: string
          details: string
          id?: string
          subject: string
          user_id: string
        }
        Update: {
          created_at?: string
          details?: string
          id?: string
          subject?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "support_requests_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      user_blocks: {
        Row: {
          blocked_id: string
          blocker_id: string
          created_at: string
        }
        ComputedFields: never
        Insert: {
          blocked_id: string
          blocker_id: string
          created_at?: string
        }
        Update: {
          blocked_id?: string
          blocker_id?: string
          created_at?: string
        }
        Relationships: [
          {
            foreignKeyName: "user_blocks_blocked_id_fkey"
            columns: ["blocked_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "user_blocks_blocker_id_fkey"
            columns: ["blocker_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      user_preferences: {
        Row: {
          preferences: NonNullable<Json>
          updated_at: string
          user_id: string
        }
        ComputedFields: never
        Insert: {
          preferences?: NonNullable<Json>
          updated_at?: string
          user_id: string
        }
        Update: {
          preferences?: NonNullable<Json>
          updated_at?: string
          user_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "user_preferences_user_id_fkey"
            columns: ["user_id"]
            isOneToOne: true
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
      user_reports: {
        Row: {
          conversation_id: string | null
          created_at: string
          details: string
          id: string
          reason: string
          reported_id: string
          reporter_id: string
        }
        ComputedFields: never
        Insert: {
          conversation_id?: string | null
          created_at?: string
          details?: string
          id?: string
          reason: string
          reported_id: string
          reporter_id: string
        }
        Update: {
          conversation_id?: string | null
          created_at?: string
          details?: string
          id?: string
          reason?: string
          reported_id?: string
          reporter_id?: string
        }
        Relationships: [
          {
            foreignKeyName: "user_reports_conversation_id_fkey"
            columns: ["conversation_id"]
            isOneToOne: false
            referencedRelation: "conversations"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "user_reports_reported_id_fkey"
            columns: ["reported_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
          {
            foreignKeyName: "user_reports_reporter_id_fkey"
            columns: ["reporter_id"]
            isOneToOne: false
            referencedRelation: "profiles"
            referencedColumns: ["id"]
          },
        ]
      }
    }
    Views: {
      [_ in never]: never
    }
    Functions: {
      can_read_attachment: { Args: { _path: string }; Returns: boolean }
      can_view_grin: {
        Args: { _grin: string; _viewer: string }
        Returns: boolean
      }
      can_view_profile_field: {
        Args: { _field: string; _owner: string }
        Returns: boolean
      }
      claim_badge_push: {
        Args: Record<PropertyKey, never>
        Returns: {
          auth: string
          conversation_id: string
          endpoint: string
          p256dh: string
          revision: string
          sound: boolean
          subscription_id: string
          total: number
          user_id: string
          vibration: boolean
        }[]
      }
      claim_push_deliveries: {
        Args: Record<PropertyKey, never>
        Returns: {
          auth: string
          body: string
          conversation_id: string
          delivery_id: string
          endpoint: string
          p256dh: string
          previews: boolean
          sound: boolean
          subscription_id: string
          vibration: boolean
        }[]
      }
      delete_message_for_everyone: {
        Args: { _msg: string }
        Returns: undefined
      }
      hide_message_for_me: { Args: { _msg: string }; Returns: undefined }
      is_blocked_in: {
        Args: { _conv: string; _user: string }
        Returns: boolean
      }
      is_contact: { Args: { _a: string; _b: string }; Returns: boolean }
      is_member: { Args: { _conv: string; _user: string }; Returns: boolean }
      mark_notifications_read: {
        Args: { _conversation: string }
        Returns: undefined
      }
      mark_notifications_unread: {
        Args: { _conversation: string }
        Returns: undefined
      }
      notification_badge_snapshot: {
        Args: Record<PropertyKey, never>
        Returns: Json
      }
      notification_unread_counts: {
        Args: Record<PropertyKey, never>
        Returns: {
          conversation_id: string
          unread_count: number
        }[]
      }
      profile_avatar: { Args: { _owner: string }; Returns: string }
      refresh_notification_badge: {
        Args: { _user: string }
        Returns: undefined
      }
      save_preferences: { Args: { _patch: Json }; Returns: Json }
      search_contact_profiles: {
        Args: { _term: string }
        Returns: {
          avatar_url: string
          display_name: string
          id: string
          username: string
        }[]
      }
      set_disappear: {
        Args: { _conv: string; _secs: number }
        Returns: undefined
      }
      set_messages_locked: {
        Args: { _conv: string; _locked: boolean }
        Returns: undefined
      }
      settings_assurance_ok: {
        Args: Record<PropertyKey, never>
        Returns: boolean
      }
      start_direct_conversation: { Args: { _other: string }; Returns: string }
      unread_counts_for_badge: {
        Args: { _user: string }
        Returns: {
          conversation_id: string
          unread_count: number
        }[]
      }
    }
    Enums: {
      [_ in never]: never
    }
    CompositeTypes: {
      [_ in never]: never
    }
  }
}

type DatabaseWithoutInternals = Omit<Database, "__InternalSupabase">

type DefaultSchema = DatabaseWithoutInternals[Extract<keyof Database, "public">]

export type Tables<
  DefaultSchemaTableNameOrOptions extends
    | keyof (DefaultSchema["Tables"] & DefaultSchema["Views"])
    | { schema: keyof DatabaseWithoutInternals },
  TableName extends (DefaultSchemaTableNameOrOptions extends {
    schema: keyof DatabaseWithoutInternals
  }
    ? keyof (DatabaseWithoutInternals[DefaultSchemaTableNameOrOptions["schema"]]["Tables"] &
        DatabaseWithoutInternals[DefaultSchemaTableNameOrOptions["schema"]]["Views"])
    : never) = never,
> = DefaultSchemaTableNameOrOptions extends {
  schema: keyof DatabaseWithoutInternals
}
  ? (DatabaseWithoutInternals[DefaultSchemaTableNameOrOptions["schema"]]["Tables"] &
      DatabaseWithoutInternals[DefaultSchemaTableNameOrOptions["schema"]]["Views"])[TableName] extends {
      Row: infer R
    }
    ? R
    : never
  : DefaultSchemaTableNameOrOptions extends keyof (DefaultSchema["Tables"] &
        DefaultSchema["Views"])
    ? (DefaultSchema["Tables"] &
        DefaultSchema["Views"])[DefaultSchemaTableNameOrOptions] extends {
        Row: infer R
      }
      ? R
      : never
    : never

export type TablesInsert<
  DefaultSchemaTableNameOrOptions extends
    | keyof DefaultSchema["Tables"]
    | { schema: keyof DatabaseWithoutInternals },
  TableName extends (DefaultSchemaTableNameOrOptions extends {
    schema: keyof DatabaseWithoutInternals
  }
    ? keyof DatabaseWithoutInternals[DefaultSchemaTableNameOrOptions["schema"]]["Tables"]
    : never) = never,
> = DefaultSchemaTableNameOrOptions extends {
  schema: keyof DatabaseWithoutInternals
}
  ? DatabaseWithoutInternals[DefaultSchemaTableNameOrOptions["schema"]]["Tables"][TableName] extends {
      Insert: infer I
    }
    ? I
    : never
  : DefaultSchemaTableNameOrOptions extends keyof DefaultSchema["Tables"]
    ? DefaultSchema["Tables"][DefaultSchemaTableNameOrOptions] extends {
        Insert: infer I
      }
      ? I
      : never
    : never

export type TablesUpdate<
  DefaultSchemaTableNameOrOptions extends
    | keyof DefaultSchema["Tables"]
    | { schema: keyof DatabaseWithoutInternals },
  TableName extends (DefaultSchemaTableNameOrOptions extends {
    schema: keyof DatabaseWithoutInternals
  }
    ? keyof DatabaseWithoutInternals[DefaultSchemaTableNameOrOptions["schema"]]["Tables"]
    : never) = never,
> = DefaultSchemaTableNameOrOptions extends {
  schema: keyof DatabaseWithoutInternals
}
  ? DatabaseWithoutInternals[DefaultSchemaTableNameOrOptions["schema"]]["Tables"][TableName] extends {
      Update: infer U
    }
    ? U
    : never
  : DefaultSchemaTableNameOrOptions extends keyof DefaultSchema["Tables"]
    ? DefaultSchema["Tables"][DefaultSchemaTableNameOrOptions] extends {
        Update: infer U
      }
      ? U
      : never
    : never

export type Enums<
  DefaultSchemaEnumNameOrOptions extends
    | keyof DefaultSchema["Enums"]
    | { schema: keyof DatabaseWithoutInternals },
  EnumName extends (DefaultSchemaEnumNameOrOptions extends {
    schema: keyof DatabaseWithoutInternals
  }
    ? keyof DatabaseWithoutInternals[DefaultSchemaEnumNameOrOptions["schema"]]["Enums"]
    : never) = never,
> = DefaultSchemaEnumNameOrOptions extends {
  schema: keyof DatabaseWithoutInternals
}
  ? DatabaseWithoutInternals[DefaultSchemaEnumNameOrOptions["schema"]]["Enums"][EnumName]
  : DefaultSchemaEnumNameOrOptions extends keyof DefaultSchema["Enums"]
    ? DefaultSchema["Enums"][DefaultSchemaEnumNameOrOptions]
    : never

export type CompositeTypes<
  PublicCompositeTypeNameOrOptions extends
    | keyof DefaultSchema["CompositeTypes"]
    | { schema: keyof DatabaseWithoutInternals },
  CompositeTypeName extends (PublicCompositeTypeNameOrOptions extends {
    schema: keyof DatabaseWithoutInternals
  }
    ? keyof DatabaseWithoutInternals[PublicCompositeTypeNameOrOptions["schema"]]["CompositeTypes"]
    : never) = never,
> = PublicCompositeTypeNameOrOptions extends {
  schema: keyof DatabaseWithoutInternals
}
  ? DatabaseWithoutInternals[PublicCompositeTypeNameOrOptions["schema"]]["CompositeTypes"][CompositeTypeName]
  : PublicCompositeTypeNameOrOptions extends keyof DefaultSchema["CompositeTypes"]
    ? DefaultSchema["CompositeTypes"][PublicCompositeTypeNameOrOptions]
    : never

export const Constants = {
  public: {
    Enums: {},
  },
} as const
