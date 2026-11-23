import { useEffect, useState } from "react";
import { Link } from "@tanstack/react-router";
import {
  Archive,
  Download,
  Upload,
  Image,
  Video,
  FileText,
  Pin,
  BellOff,
  HardDrive,
  Trash2,
} from "lucide-react";
import { toast } from "sonner";
import { supabase } from "@/integrations/supabase/client";
import { useSettings } from "@/lib/preferences";
import { archiveSchema } from "@/lib/settings-schema";
import { Button } from "@/components/ui/button";
import { formatSize } from "@/components/chat/attachments";
import { Section, Toggle, Item, Unavailable } from "./ui";
type Conv = { id: string; name: string; archived: boolean; pinned: boolean; muted: boolean };
type FileRow = {
  id: string;
  attachment_name: string | null;
  attachment_size: number | null;
  attachment_path: string | null;
  conversation_id: string;
};
export function StorageSettings({ me }: { me: string }) {
  const { prefs: p, update } = useSettings();
  const [convs, setConvs] = useState<Conv[] | null>(null);
  const [files, setFiles] = useState<FileRow[]>([]);
  const [restored, setRestored] = useState<{ body: string; created_at: string }[]>([]);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    load();
    supabase
      .from("personal_archives")
      .select("archive")
      .eq("user_id", me)
      .maybeSingle()
      .then(({ data }) => {
        const a = archiveSchema.safeParse(data?.archive);
        if (a.success) setRestored(a.data.messages);
      });
  }, [me]);
  async function load() {
    const [{ data: members, error }, { data: settings }, { data: f }] = await Promise.all([
      supabase.from("conversation_members").select("conversation_id").eq("user_id", me),
      supabase.from("conversation_preferences").select("*").eq("user_id", me),
      supabase
        .from("messages")
        .select("id,attachment_name,attachment_size,attachment_path,conversation_id")
        .eq("sender_id", me)
        .not("attachment_path", "is", null)
        .order("attachment_size", { ascending: false })
        .limit(1000),
    ]);
    if (error) {
      toast.error("Discussions indisponibles");
      return;
    }
    const rows = await Promise.all(
      (members ?? []).map(async (m) => {
        const { data } = await supabase
          .from("conversation_members")
          .select("profiles(display_name)")
          .eq("conversation_id", m.conversation_id)
          .neq("user_id", me)
          .limit(1);
        const s = settings?.find((x) => x.conversation_id === m.conversation_id);
        return {
          id: m.conversation_id,
          name: data?.[0]?.profiles?.display_name ?? "Discussion",
          archived: s?.archived ?? false,
          pinned: s?.pinned ?? false,
          muted: s?.muted ?? false,
        };
      }),
    );
    setConvs(rows);
    setFiles(f ?? []);
  }
  async function change(c: Conv, key: "archived" | "pinned" | "muted") {
    const { error } = await supabase
      .from("conversation_preferences")
      .upsert({
        user_id: me,
        conversation_id: c.id,
        archived: key === "archived" ? !c.archived : c.archived,
        pinned: key === "pinned" ? !c.pinned : c.pinned,
        muted: key === "muted" ? !c.muted : c.muted,
      });
    if (error) toast.error("Réglage non enregistré");
    else {
      setConvs((v) => v?.map((x) => (x.id === c.id ? { ...x, [key]: !c[key] } : x)) ?? null);
      toast.success("Discussion mise à jour");
    }
  }
  async function backup() {
    setBusy(true);
    const messages: {
      id: string;
      conversation_id: string;
      body: string;
      created_at: string;
      sender_id: string;
    }[] = [];
    let offset = 0;
    let failed = false;
    while (offset < 50000) {
      const { data, error } = await supabase
        .from("messages")
        .select("id,conversation_id,body,created_at,sender_id")
        .is("deleted_at", null)
        .order("created_at")
        .range(offset, offset + 999);
      if (error) {
        failed = true;
        break;
      }
      messages.push(...(data ?? []));
      if ((data?.length ?? 0) < 1000) break;
      offset += 1000;
    }
    if (failed) toast.error("Export impossible");
    else {
      const blob = new Blob(
        [JSON.stringify({ format: "ogrin-personal-archive", version: 1, messages }, null, 2)],
        { type: "application/json" },
      );
      const u = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = u;
      a.download = "ogrin-conversations.json";
      a.click();
      URL.revokeObjectURL(u);
      toast.success("Archive exportée — textes uniquement");
    }
    setBusy(false);
  }
  async function restore(file: File) {
    if (file.size > 20 * 1024 * 1024) {
      toast.error("Archive trop volumineuse (20 Mo maximum)");
      return;
    }
    try {
      const a = archiveSchema.parse(JSON.parse(await file.text()));
      if (
        !confirm(
          `Restaurer ${a.messages.length} messages dans votre archive personnelle ? Les discussions originales ne seront pas modifiées.`,
        )
      )
        return;
      setBusy(true);
      const { error } = await supabase
        .from("personal_archives")
        .upsert({ user_id: me, archive: a, updated_at: new Date().toISOString() });
      if (error) throw new Error();
      setRestored(a.messages);
      toast.success("Archive personnelle restaurée");
    } catch {
      toast.error("Archive invalide ou restauration impossible");
    }
    setBusy(false);
  }
  async function remove(f: FileRow) {
    if (
      !f.attachment_path ||
      !confirm("Supprimer ce fichier du stockage ? Il ne sera plus disponible dans la discussion.")
    )
      return;
    const { error } = await supabase.storage.from("attachments").remove([f.attachment_path]);
    if (error) toast.error("Suppression impossible (discussion verrouillée ou permission refusée)");
    else {
      setFiles((v) => v.filter((x) => x.id !== f.id));
      toast.success("Fichier supprimé");
    }
  }
  return (
    <>
      <Section title="Sauvegarde">
        <Item
          icon={Download}
          label="Exporter mes conversations"
          hint="Archive JSON des textes accessibles, sans les fichiers."
        />
        <div className="flex flex-wrap gap-2 px-5 pb-4">
          <Button disabled={busy} onClick={backup}>
            <Download />
            Exporter
          </Button>
          <label className="cursor-pointer rounded-lg border border-border px-4 py-2 text-sm font-medium">
            Restaurer une archive
            <input
              type="file"
              accept="application/json"
              hidden
              aria-label="Restaurer une archive"
              onChange={(e) => {
                const f = e.target.files?.[0];
                if (f) restore(f);
              }}
            />
          </label>
        </div>
        {restored.length > 0 && (
          <details className="px-5 pb-4">
            <summary className="font-semibold">Archive personnelle ({restored.length})</summary>
            <div className="max-h-72 overflow-y-auto">
              {restored.slice(-100).map((m, i) => (
                <p key={i} className="border-b py-2 text-sm">
                  {m.body}
                  <span className="block text-xs text-muted-foreground">
                    {new Date(m.created_at).toLocaleString("fr-FR")}
                  </span>
                </p>
              ))}
            </div>
          </details>
        )}
      </Section>
      <Section title="Mes discussions">
        {convs === null ? (
          <p className="p-4">Chargement…</p>
        ) : !convs.length ? (
          <p className="p-4 text-sm text-muted-foreground">Aucune discussion</p>
        ) : (
          convs.map((c) => (
            <div key={c.id} className="p-4">
              <Link to="/chat/$id" params={{ id: c.id }} className="font-semibold text-primary">
                {c.name}
              </Link>
              <div className="mt-2 flex flex-wrap gap-2">
                {(
                  [
                    { key: "archived", icon: Archive, label: "Archiver" },
                    { key: "pinned", icon: Pin, label: "Épingler" },
                    { key: "muted", icon: BellOff, label: "Muet" },
                  ] as const
                ).map(({ key, icon: Icon, label }) => (
                  <Button
                    key={key}
                    size="sm"
                    variant={c[key] ? "default" : "secondary"}
                    aria-pressed={c[key]}
                    onClick={() => change(c, key)}
                  >
                    <Icon />
                    {label}
                  </Button>
                ))}
              </div>
            </div>
          ))
        )}
      </Section>
      <Section title="Stockage">
        <Item
          icon={HardDrive}
          label={formatSize(files.reduce((a, f) => a + (f.attachment_size ?? 0), 0)) || "0 Mo"}
          hint="Fichiers envoyés chargés (jusqu’à 1 000 fichiers)."
        />
        {files.slice(0, 20).map((f) => (
          <Item
            key={f.id}
            icon={FileText}
            label={f.attachment_name ?? "Fichier"}
            hint={formatSize(f.attachment_size)}
          >
            <Button
              variant="ghost"
              size="icon"
              aria-label={`Supprimer ${f.attachment_name ?? "fichier"}`}
              onClick={() => remove(f)}
            >
              <Trash2 />
            </Button>
          </Item>
        ))}
      </Section>
      <Section title="Chargement automatique">
        <Toggle
          icon={Image}
          label="Images"
          checked={p.autoImages}
          onChange={(v) => update({ autoImages: v })}
        />
        <Toggle
          icon={Video}
          label="Vidéos"
          checked={p.autoVideos}
          onChange={(v) => update({ autoVideos: v })}
        />
        <Toggle
          icon={FileText}
          label="Documents"
          checked={p.autoDocuments}
          onChange={(v) => update({ autoDocuments: v })}
        />
        <Unavailable
          icon={Image}
          label="Qualité d’envoi"
          reason="Qualité originale conservée. Compression adaptative à intégrer."
        />
        <Unavailable
          icon={Pin}
          label="Messages épinglés"
          reason="Épinglage de messages à développer ; discussions épinglées disponibles ci-dessus."
        />
      </Section>
    </>
  );
}
