import { useState } from "react";
import { useParams } from "react-router";
import { AppShell } from "../layouts/AppShell";
import {
  Stack,
  Grid,
  PageHeader,
  SectionHeader,
} from "../shared/components/layout/Layout";
import { Breadcrumb } from "../shared/components/navigation/Breadcrumb";
import { Tabs } from "../shared/components/navigation/Tabs";
import { Pagination } from "../shared/components/navigation/Pagination";
import { DropdownMenu } from "../shared/components/navigation/DropdownMenu";
import { Avatar, Card, Badge } from "../shared/components/display/Display";
import { Button, IconButton } from "../shared/components/actions/Button";
import { Illustration } from "../shared/components/Illustration";
import { illustrations } from "../shared/assets/illustrations";
import { ToastProvider, useToast } from "../shared/components/feedback/Toast";
import { useTheme } from "../shared/theme/Theme";

const paths = {
  overview: "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z",
  links: "M10 14l4-4M9 8l2-2a5 5 0 0 1 7 7l-2 2M15 16l-2 2a5 5 0 0 1-7-7l2-2",
  layout: "M3 4h18v16H3zM3 10h18M11 10v10",
  settings: "M3 7h5m4 0h9M3 17h9m4 0h5M8 5h4v4H8zM12 15h4v4h-4z",
  help: "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M9 9a3 3 0 1 1 4 3c-1 .5-1 1-1 2M12 17v.1",
  moon: "M21 13A9 9 0 0 1 11 3a9 9 0 1 0 10 10Z",
  down: "m6 9 6 6 6-6",
  more: "M4 12h1m6 0h1m6 0h1",
  arrow: "M4 12h16m-6-6 6 6-6 6",
};
function Icon({ name }: { name: keyof typeof paths }) {
  return (
    <svg
      aria-hidden
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <path d={paths[name]} />
    </svg>
  );
}
const home = "/__preview/navigation";
const destinations = [
  { label: "Overview", to: home, icon: <Icon name="overview" /> },
  {
    label: "Link samples",
    to: home + "/links",
    icon: <Icon name="links" />,
    badge: "New",
  },
  {
    label: "Layout collection",
    to: home + "/layout",
    icon: <Icon name="layout" />,
  },
  {
    label: "Preferences",
    to: home + "/settings",
    icon: <Icon name="settings" />,
  },
  {
    label: "Help & documentation",
    to: home + "/help",
    icon: <Icon name="help" />,
  },
];
function Account({
  compact = false,
  label = "Account menu",
}: {
  compact?: boolean;
  label?: string;
}) {
  const notify = useToast();
  return (
    <DropdownMenu
      label={"ML Mira · " + label}
      trigger={
        <>
          <Avatar name="Mira Lane" decorative />
          {!compact && (
            <span className="hidden items-center gap-2 pr-2 sm:flex">
              &nbsp;Mira <Icon name="down" />
            </span>
          )}
        </>
      }
      heading="Mira Lane · Demo account"
      items={[
        {
          label: "Preferences",
          icon: <Icon name="settings" />,
          to: home + "/settings",
        },
        { label: "Workspace management", disabled: true, action: () => {} },
        {
          label: "Help & documentation",
          to: home + "/help",
          icon: <Icon name="help" />,
        },
        {
          label: "Reset example",
          destructive: true,
          separate: true,
          action: () =>
            notify({ tone: "info", message: "Preview reset requested" }),
        },
      ]}
    />
  );
}
function Appearance() {
  const { resolved, select } = useTheme();
  const next = resolved === "light" ? "dark" : "light";
  return (
    <IconButton
      label={"Switch to " + next + " appearance"}
      variant="outline"
      onClick={() => select(next)}
    >
      <Icon name="moon" />
    </IconButton>
  );
}
export function NavigationPreview() {
  return (
    <ToastProvider>
      <Showcase />
    </ToastProvider>
  );
}
function Showcase() {
  const { section } = useParams();
  const [stress, setStress] = useState(false);
  const [page, setPage] = useState(1);
  const notify = useToast();
  const title =
    destinations.find((d) => d.to === (section ? home + "/" + section : home))
      ?.label ?? "Preview";
  const groups = [destinations.slice(0, 3), destinations.slice(3)];
  if (stress || section === "long")
    groups[1]?.push({
      label: "Long navigation label for international workspace collaborators",
      icon: <Icon name="help" />,
      to: home + "/long",
    });
  const popup = (
    <DropdownMenu
      label="Collection actions"
      trigger={
        <span className="px-2">
          <Icon name="more" />
        </span>
      }
      items={[
        {
          label: "Show sample details",
          action: () => notify({ tone: "info", message: "Preview only" }),
        },
        {
          label: "Open the complete directory of layout and spacing examples",
          to: home + "/layout",
        },
        {
          label: "Clear selection",
          destructive: true,
          separate: true,
          action: () =>
            notify({ tone: "success", message: "Selection cleared" }),
        },
      ]}
    />
  );
  return (
    <AppShell
      groups={groups}
      context={
        <>
          <div className="hidden sm:block">
            <Breadcrumb
              parents={[{ label: "Workspace", to: home }]}
              current={title}
            />
          </div>
          <span className="sm:hidden">{title}</span>
        </>
      }
      actions={
        <>
          <Appearance />
          <Account />
        </>
      }
      footer={(compact) => (
        <Stack
          row
          wrap
          items="center"
          placement={compact ? "center" : "between"}
          gap={2}
        >
          <Account label="Workspace menu" compact={compact} />
          {!compact && <Badge>Demo</Badge>}
          <span className="lg:hidden">
            <Appearance />
          </span>
        </Stack>
      )}
    >
      <Stack gap={6}>
        <PageHeader
          title={
            stress
              ? "Navigation and layout patterns for shared workspaces with unusually long names"
              : section
                ? title
                : "Workspace guide"
          }
          description="Design preview · Explore the shell with sample content."
          actions={
            <Button
              variant="secondary"
              aria-pressed={stress}
              onClick={() => setStress(!stress)}
            >
              {stress ? "Use short labels" : "Test long labels"}
            </Button>
          }
        />
        <Card>
          <SectionHeader
            title="Pattern library"
            description="Switch panels with the arrow keys and Enter."
            actions={popup}
          />
          <Tabs
            label="Pattern library"
            tabs={[
              {
                id: "navigation",
                label: "Navigation",
                panel: (
                  <Grid>
                    <Card surface="lavender">
                      <Stack items="start" gap={3}>
                        <Icon name="overview" />
                        <SectionHeader level={3} title="Find your way" />
                        <p className="text-sm">
                          Use the workspace menu to explore sample destinations.
                        </p>
                        <Button
                          variant="outline"
                          className="text-ink"
                          onClick={() => setPage(1)}
                        >
                          First page
                        </Button>
                      </Stack>
                    </Card>
                    <Card surface="mint">
                      <Stack row items="center" wrap>
                        <div className="min-w-0 flex-1">
                          <SectionHeader level={3} title="Quick tip" />
                          <p className="mt-2 text-sm">
                            Press Escape to close a menu or drawer.
                          </p>
                        </div>
                        <div className="w-24 max-w-full">
                          <Illustration {...illustrations.capsule} decorative />
                        </div>
                      </Stack>
                    </Card>
                  </Grid>
                ),
              },
              {
                id: "layout",
                label: "Layout",
                panel: (
                  <Grid>
                    <Card surface="blue">Responsive columns</Card>
                    <Card surface="peach">Flexible spacing</Card>
                  </Grid>
                ),
              },
              { id: "future", label: "Reserved", disabled: true, panel: null },
              {
                id: "keyboard",
                label: "Keyboard",
                panel: (
                  <p>
                    Use Home and End to reach the first and last available tabs.
                    Press Space to select.
                  </p>
                ),
              },
            ]}
          />
        </Card>
        <Card>
          <SectionHeader
            title="Sample pages"
            metadata={
              <p className="text-sm text-secondary">
                Page numbers are examples only.
              </p>
            }
          />
          <Pagination
            page={page}
            totalPages={stress ? 1000000 : 12}
            onChange={setPage}
          />
        </Card>
      </Stack>
    </AppShell>
  );
}
