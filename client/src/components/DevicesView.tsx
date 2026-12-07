import { useMemo, useState } from "react";
import {
  Eye,
  Laptop,
  LayoutGrid,
  List,
  Monitor,
  Pencil,
  Search,
  Smartphone,
  Star,
  X,
} from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
import { openSession, removeRecentDevice, starDevice, updateDeviceMeta } from "../lib/actions";
import type { SavedDevice } from "../lib/api";
import { deviceTitle, fmtCode, matchDevice, relativeTime } from "../lib/devices";
import { useLang, useT } from "../lib/i18n";
import { BACKDROP_MOTION, MODAL_MOTION, useReducedMotionSpring } from "../lib/motion-physics";
import { store, useStore } from "../lib/store";
import { Select } from "./Select";
import { Badge } from "./ui/Badge";
import { Button } from "./ui/Button";
import { Card } from "./ui/Card";
import { cn } from "./ui/cn";
import { Input } from "./ui/Input";
import { SegmentedControl } from "./ui/SegmentedControl";

type DeviceViewMode = "grid" | "list";

function PlatformIcon({ os }: { os: string }) {
  const lower = os.toLowerCase();
  if (lower.includes("android") || lower.includes("ios") || lower.includes("iphone") || lower.includes("ipad")) {
    return <Smartphone size={15} strokeWidth={1.5} aria-hidden />;
  }
  if (lower.includes("mac")) {
    return <Laptop size={15} strokeWidth={1.5} aria-hidden />;
  }
  return <Monitor size={15} strokeWidth={1.5} aria-hidden />;
}

export function DevicesView() {
  const t = useT();
  const lang = useLang();
  const devices = useStore((s) => s.devices);
  const sessions = useStore((s) => s.sessions);
  const [query, setQuery] = useState("");
  const [filterStar, setFilterStar] = useState(false);
  const [groupFilter, setGroupFilter] = useState("__all__");
  const [viewMode, setViewMode] = useState<DeviceViewMode>("grid");
  const [editing, setEditing] = useState<SavedDevice | null>(null);
  const { reduced, morph } = useReducedMotionSpring();

  const groups = useMemo(
    () => [...new Set(devices.map((d) => d.group?.trim()).filter((g): g is string => Boolean(g)))],
    [devices],
  );

  const groupOptions = useMemo(
    () => [
      { value: "__all__", label: t("devices.groupAll") },
      { value: "__none__", label: t("devices.ungrouped") },
      ...groups.map((g) => ({ value: g, label: g })),
    ],
    [groups, t],
  );

  const visible = useMemo(() => {
    const now = Date.now();
    return devices
      .filter((d) => {
        if (filterStar && !d.starred) return false;
        if (groupFilter === "__none__" && d.group?.trim()) return false;
        if (groupFilter !== "__all__" && groupFilter !== "__none__" && d.group?.trim() !== groupFilter) return false;
        return matchDevice(d, query);
      })
      .sort((a, b) => Number(Boolean(b.starred)) - Number(Boolean(a.starred)) || b.lastUsed - a.lastUsed)
      .map((d) => ({
        d,
        rel: relativeTime(d.lastUsed, now, lang),
        live: sessions.some((s) => s.code === d.code && s.state === "live"),
      }));
  }, [devices, filterStar, groupFilter, lang, query, sessions]);

  return (
    <div className="mx-auto flex w-full max-w-[960px] flex-col gap-5">
      <div className="page-head">
        <div>
          <h1>{t("nav.allDevices")}</h1>
          <p className="page-subtitle">{t("devices.hint")}</p>
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <div className="flex flex-wrap items-center gap-2.5 flex-1 min-w-0">
          <div className="relative flex-1 min-w-[200px] max-w-[300px]">
            <Search
              size={14}
              strokeWidth={1.5}
              className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-[var(--text-3)]"
              aria-hidden
            />
            <Input
              className="pl-8.5"
              value={query}
              placeholder={t("devices.search")}
              onChange={(e) => setQuery(e.target.value)}
            />
          </div>

          <SegmentedControl<"all" | "starred">
            size="sm"
            ariaLabel={t("nav.allDevices")}
            value={filterStar ? "starred" : "all"}
            options={[
              { value: "all", label: t("devices.filterAll") },
              { value: "starred", label: t("devices.filterStarred") },
            ]}
            onChange={(v) => setFilterStar(v === "starred")}
          />

          <Select
            value={groupFilter}
            options={groupOptions}
            ariaLabel={t("devices.groupLabel")}
            onChange={setGroupFilter}
          />
        </div>

        <SegmentedControl<DeviceViewMode>
          size="sm"
          ariaLabel={t("devices.viewGrid")}
          value={viewMode}
          options={[
            {
              value: "grid",
              label: <LayoutGrid size={14} strokeWidth={1.5} aria-label={t("devices.viewGrid")} />,
              title: t("devices.viewGrid"),
            },
            {
              value: "list",
              label: <List size={14} strokeWidth={1.5} aria-label={t("devices.viewList")} />,
              title: t("devices.viewList"),
            },
          ]}
          onChange={setViewMode}
        />
      </div>

      {visible.length === 0 ? (
        <Card className="empty-state-card">
          <div className="empty-state-icon">
            <Monitor size={26} strokeWidth={1.5} aria-hidden />
          </div>
          <h2 className="empty-state-title">
            {t(devices.length === 0 ? "devices.emptyTitle" : "devices.noMatchTitle")}
          </h2>
          <p className="empty-state-desc">
            {t(devices.length === 0 ? "devices.empty" : "devices.noMatch")}
          </p>
          {devices.length === 0 ? (
            <Button variant="primary" size="sm" onClick={() => store.setNav("assist")}>
              {t("empty.goAssist")}
            </Button>
          ) : (
            <Button
              variant="secondary"
              size="sm"
              onClick={() => {
                setQuery("");
                setFilterStar(false);
                setGroupFilter("__all__");
              }}
            >
              {t("devices.clearFilter")}
            </Button>
          )}
        </Card>
      ) : (
        <AnimatePresence mode="popLayout" initial={false}>
          {viewMode === "grid" ? (
            <motion.div
              key="grid"
              initial={reduced ? { opacity: 0 } : { opacity: 0, y: 6 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, transition: { duration: reduced ? 0 : 0.12 } }}
              transition={morph}
              className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3"
            >
          {visible.map(({ d, rel, live }) => (
            <Card
              key={d.code}
              padding="sm"
              interactive
              className="min-w-0 w-full flex flex-col justify-between gap-3"
            >
              <div className="flex items-start justify-between gap-2 min-w-0">
                <div className="flex items-start gap-2.5 min-w-0 flex-1">
                  <span className="mt-0.5 inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[8px] border border-[var(--border)] bg-[var(--surface-0)] text-[var(--text-2)]">
                    <PlatformIcon os={d.os} />
                  </span>
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-1.5 min-w-0">
                      {live && (
                        <span
                          className="h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--emerald)]"
                          title={t("devices.statusConnected")}
                        />
                      )}
                      <strong className="truncate text-[14px] font-semibold text-[var(--text)]">
                        {deviceTitle(d)}
                      </strong>
                      {d.group?.trim() && <Badge>{d.group.trim()}</Badge>}
                    </div>
                    <div className="mt-0.5 font-mono text-[11.5px] text-[var(--text-3)] tabular-nums truncate">
                      {fmtCode(d.code)}
                      {d.name && d.alias ? ` · ${d.name}` : ""}
                    </div>
                    <div className="mt-1 text-[11.5px] text-[var(--text-3)]">
                      {d.os ? `${d.os} · ` : ""}
                      {rel ? t("devices.lastUsed", { time: rel }) : ""}
                    </div>
                  </div>
                </div>

                <div className="flex shrink-0 items-center gap-0.5">
                  <Button
                    variant="ghost"
                    size="icon"
                    className={cn("h-7 w-7", d.starred && "text-amber-500 hover:text-amber-500")}
                    title={t(d.starred ? "partner.starRemove" : "partner.starAdd")}
                    onClick={() => void starDevice(d.code, !d.starred)}
                  >
                    <Star size={14} strokeWidth={1.5} fill={d.starred ? "currentColor" : "none"} aria-hidden />
                  </Button>
                  <Button
                    variant="ghost"
                    size="icon"
                    className="h-7 w-7"
                    title={t("devices.editMeta")}
                    onClick={() => setEditing(d)}
                  >
                    <Pencil size={13.5} strokeWidth={1.5} aria-hidden />
                  </Button>
                  <Button
                    variant="ghost"
                    size="icon"
                    className="h-7 w-7 text-[var(--text-3)] hover:text-[var(--danger)]"
                    title={t("devices.forget")}
                    onClick={() => void removeRecentDevice(d.code)}
                  >
                    <X size={13.5} strokeWidth={1.5} aria-hidden />
                  </Button>
                </div>
              </div>

              <div className="flex items-center gap-2 border-t border-[var(--divider)] pt-2.5">
                <Button
                  variant="primary"
                  size="sm"
                  className="h-8 flex-1 text-[12.5px]"
                  onClick={() => void openSession(d.code, d.quality ?? undefined, { mode: "control" })}
                >
                  <Monitor size={13.5} strokeWidth={1.5} aria-hidden />
                  <span>{t("devices.actionControl")}</span>
                </Button>
                <Button
                  variant="secondary"
                  size="sm"
                  className="h-8 text-[12.5px]"
                  onClick={() => void openSession(d.code, d.quality ?? undefined, { mode: "watch" })}
                >
                  <Eye size={13.5} strokeWidth={1.5} aria-hidden />
                  <span>{t("devices.actionWatch")}</span>
                </Button>
              </div>
            </Card>
          ))}
            </motion.div>
          ) : (
            <motion.div
              key="list"
              initial={reduced ? { opacity: 0 } : { opacity: 0, y: 6 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, transition: { duration: reduced ? 0 : 0.12 } }}
              transition={morph}
            >
              <Card padding="none" className="divide-y divide-[var(--divider)]">
          {visible.map(({ d, rel, live }) => (
            <div
              key={d.code}
              className="flex flex-wrap items-center justify-between gap-3 px-4 py-3 transition-colors hover:bg-[var(--surface-3)]/50"
            >
              <div className="flex items-center gap-3 min-w-0 flex-1">
                <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[8px] border border-[var(--border)] bg-[var(--surface-0)] text-[var(--text-2)]">
                  <PlatformIcon os={d.os} />
                </span>
                <div className="min-w-0">
                  <div className="flex items-center gap-2 flex-wrap">
                    {live && (
                      <span
                        className="h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--emerald)]"
                        title={t("devices.statusConnected")}
                      />
                    )}
                    <span className="truncate text-[13.5px] font-semibold text-[var(--text)]">
                      {deviceTitle(d)}
                    </span>
                    <span className="font-mono text-[12px] text-[var(--text-3)] tabular-nums">
                      {fmtCode(d.code)}
                    </span>
                    {d.group?.trim() && <Badge>{d.group.trim()}</Badge>}
                  </div>
                  <div className="mt-0.5 text-[11.5px] text-[var(--text-3)]">
                    {d.os ? `${d.os} · ` : ""}
                    {rel ? t("devices.lastUsed", { time: rel }) : ""}
                  </div>
                </div>
              </div>

              <div className="flex shrink-0 items-center gap-1.5">
                <Button
                  variant="ghost"
                  size="icon"
                  className={cn("h-7 w-7", d.starred && "text-amber-500 hover:text-amber-500")}
                  title={t(d.starred ? "partner.starRemove" : "partner.starAdd")}
                  onClick={() => void starDevice(d.code, !d.starred)}
                >
                  <Star size={14} strokeWidth={1.5} fill={d.starred ? "currentColor" : "none"} aria-hidden />
                </Button>
                <Button
                  variant="ghost"
                  size="icon"
                  className="h-7 w-7"
                  title={t("devices.editMeta")}
                  onClick={() => setEditing(d)}
                >
                  <Pencil size={13.5} strokeWidth={1.5} aria-hidden />
                </Button>
                <Button
                  variant="ghost"
                  size="icon"
                  className="h-7 w-7 text-[var(--text-3)] hover:text-[var(--danger)]"
                  title={t("devices.forget")}
                  onClick={() => void removeRecentDevice(d.code)}
                >
                  <X size={13.5} strokeWidth={1.5} aria-hidden />
                </Button>
                <Button
                  variant="secondary"
                  size="sm"
                  className="h-7 px-2.5 text-[12px]"
                  onClick={() => void openSession(d.code, d.quality ?? undefined, { mode: "watch" })}
                >
                  <Eye size={13} strokeWidth={1.5} aria-hidden />
                  <span>{t("devices.actionWatch")}</span>
                </Button>
                <Button
                  variant="primary"
                  size="sm"
                  className="h-7 px-2.5 text-[12px]"
                  onClick={() => void openSession(d.code, d.quality ?? undefined, { mode: "control" })}
                >
                  <Monitor size={13} strokeWidth={1.5} aria-hidden />
                  <span>{t("devices.actionControl")}</span>
                </Button>
              </div>
            </div>
          ))}
              </Card>
            </motion.div>
          )}
        </AnimatePresence>
      )}

      <AnimatePresence>
        {editing && <EditDeviceModal key={editing.code} device={editing} onClose={() => setEditing(null)} />}
      </AnimatePresence>
    </div>
  );
}

function EditDeviceModal({ device, onClose }: { device: SavedDevice; onClose: () => void }) {
  const t = useT();
  const [alias, setAlias] = useState(device.alias ?? "");
  const [group, setGroup] = useState(device.group ?? "");
  const [busy, setBusy] = useState(false);
  const { reduced, snappy, morph } = useReducedMotionSpring();

  const save = async () => {
    setBusy(true);
    try {
      await updateDeviceMeta(device.code, alias, group);
      onClose();
    } finally {
      setBusy(false);
    }
  };

  return (
    <motion.div
      initial={BACKDROP_MOTION.initial}
      animate={BACKDROP_MOTION.animate}
      exit={BACKDROP_MOTION.exit}
      transition={snappy}
      className="modal-backdrop"
      data-tauri-drag-region="false"
      onMouseDown={() => !busy && onClose()}
    >
      <motion.div
        initial={reduced ? { opacity: 0 } : MODAL_MOTION.initial}
        animate={MODAL_MOTION.animate}
        exit={reduced ? { opacity: 0 } : MODAL_MOTION.exit}
        transition={morph}
        className="modal"
        role="dialog"
        aria-modal="true"
        onMouseDown={(e) => e.stopPropagation()}
      >
        <h3>
          {t("devices.editMeta")} · <span className="font-mono tabular-nums">{fmtCode(device.code)}</span>
        </h3>
        <div className="mt-3.5 flex flex-col gap-3">
          <label className="host-col">
            <span className="host-col-label">{t("devices.aliasLabel")}</span>
            <Input value={alias} placeholder={device.name} onChange={(e) => setAlias(e.target.value)} />
          </label>
          <label className="host-col">
            <span className="host-col-label">{t("devices.groupLabel")}</span>
            <Input value={group} placeholder={t("devices.ungrouped")} onChange={(e) => setGroup(e.target.value)} />
          </label>
        </div>
        <div className="modal-actions">
          <Button variant="ghost" size="sm" disabled={busy} onClick={onClose}>
            {t("confirm.cancel")}
          </Button>
          <Button variant="primary" size="sm" loading={busy} onClick={() => void save()}>
            {t("devices.saveMeta")}
          </Button>
        </div>
      </motion.div>
    </motion.div>
  );
}
