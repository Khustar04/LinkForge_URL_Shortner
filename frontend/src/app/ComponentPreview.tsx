import { Button, IconButton } from "../shared/components/actions/Button";
import {
  FormField,
  Input,
  Textarea,
  Select,
  RadioGroup,
  Checkbox,
} from "../shared/components/forms/Fields";
import {
  Card,
  Badge,
  MetricCard,
  Avatar,
  Divider,
} from "../shared/components/display/Display";
import { Tooltip } from "../shared/components/overlay/Tooltip";
import { useCopyLink } from "../shared/hooks/useCopyLink";

const exampleUrl = "https://example.com/LinkForge";

const paths = {
  plus: "M12 5v14M5 12h14",
  arrow: "M4 12h16m-7-7 7 7-7 7",
  link: "M10 14l4-4M9 8l2-2a5 5 0 0 1 7 7l-2 2M15 16l-2 2a5 5 0 0 1-7-7l2-2",
  copy: "M9 9h11v11H9zM15 6V4H4v11h2",
  chart: "M3 18l6-7 4 3 8-9m-6 0h6v6",
  help: "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M9 9a3 3 0 1 1 4 3c-1 .5-1 1-1 2M12 17v.1",
};
function Icon({ name }: { name: keyof typeof paths }) {
  return (
    <svg
      aria-hidden
      width="18"
      height="18"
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
export function ComponentPreview() {
  const copyLink = useCopyLink();
  return (
    <section
      aria-label="Component showcase"
      className="space-y-5 bg-surface py-6"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-headline-lg">Core components</h2>
          <p className="mt-2 text-secondary">
            Development fixtures only. Values are illustrative.
          </p>
        </div>
        <Tooltip text="These examples use local data and never submit requests.">
          <IconButton label="About fixtures">
            <Icon name="help" />
          </IconButton>
        </Tooltip>
      </div>
      <div className="grid gap-4 lg:grid-cols-2">
        <Card header={<h3>Actions</h3>}>
          <div className="flex flex-wrap items-center gap-3">
            <Button leading={<Icon name="plus" />}>Create link</Button>
            <Button
              size="sm"
              variant="secondary"
              trailing={<Icon name="arrow" />}
            >
              Next
            </Button>
            <Button variant="outline">Cancel</Button>
          </div>
          <div className="flex items-center justify-between gap-3 rounded-md bg-muted p-2 pl-4">
            <code className="select-all font-mono text-mono-md wrap-anywhere">
              {exampleUrl}
            </code>
            <IconButton
              label="Copy example URL"
              className="shrink-0"
              onClick={() => void copyLink(exampleUrl)}
            >
              <Icon name="copy" />
            </IconButton>
          </div>
          <Divider />
          <div className="flex flex-wrap items-center gap-3">
            <Button variant="ghost">Reset</Button>
            <Button variant="destructive">Delete</Button>
            <Button disabled>Disabled</Button>
            <Button loading>Saving</Button>
          </div>
        </Card>
        <Card
          header={<h3>Status &amp; identity</h3>}
          footer={
            <div className="flex flex-wrap items-center gap-3">
              <Avatar name="Maya Lin" decorative />
              <span>Maya Lin</span>
              <Divider vertical />
              <Avatar name="李 明" />
              <Avatar name="" />
            </div>
          }
        >
          <div className="flex flex-wrap gap-2">
            <Badge>Draft</Badge>
            <Badge tone="primary">Alias</Badge>
            <Badge tone="success">Active</Badge>
            <Badge tone="warning">Expiring</Badge>
            <Badge tone="error">Expired</Badge>
            <Badge tone="info">Shared</Badge>
          </div>
        </Card>
      </div>
      <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-4">
        <MetricCard
          label="Total clicks"
          value="148.9K"
          description="Example total"
          surface="lavender"
          icon={<Icon name="chart" />}
        />
        <MetricCard
          label="Daily average"
          value="1,428"
          surface="mint"
          description="Example average"
        />
        <MetricCard
          label="Highest daily click count"
          value="12,345,678"
          surface="peach"
        />
        <MetricCard
          label="Report"
          surface="blue"
          description="No value supplied"
        />
      </div>
      <div className="grid items-start gap-4 md:grid-cols-2">
        <Card header={<h3>Text fields</h3>}>
          <FormField
            required
            label="Destination URL"
            hint="Include the protocol."
          >
            <Input
              type="url"
              placeholder="https://example.org"
              leading={<Icon name="link" />}
            />
          </FormField>
          <FormField label="Custom alias" error="This alias is already taken.">
            <Input
              defaultValue="spring-kit"
              className="font-mono text-mono-md"
            />
          </FormField>
          <FormField label="Read-only reference">
            <Input
              readOnly
              value="sample-01"
              trailing={
                <Tooltip text="This value is fixed in the example.">
                  <IconButton variant="ghost" label="Reference details">
                    <Icon name="help" />
                  </IconButton>
                </Tooltip>
              }
            />
          </FormField>
          <FormField label="Description">
            <Textarea rows={2} placeholder="Add a note" />
          </FormField>
        </Card>
        <Card
          header={<h3>Choices</h3>}
          footer={
            <Button fullWidth size="lg" trailing={<Icon name="arrow" />}>
              Continue
            </Button>
          }
        >
          <FormField label="Date range">
            <Select>
              <option>Last 7 days</option>
              <option>Last 30 days</option>
            </Select>
          </FormField>
          <FormField label="Disabled field">
            <Input disabled defaultValue="Not editable" />
          </FormField>
          <div>
            <Checkbox label="Include details" defaultChecked />
            <Checkbox label="Mixed selection" indeterminate />
            <Checkbox disabled label="Disabled choice" />
          </div>
          <Divider decorative />
          <RadioGroup
            legend="Layout"
            defaultValue="cards"
            options={[
              { value: "cards", label: "Cards" },
              { value: "list", label: "List" },
            ]}
          />
        </Card>
      </div>
    </section>
  );
}
