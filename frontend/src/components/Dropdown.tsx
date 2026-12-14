import { useRef } from "react";
import { DirectionProvider } from "@base-ui/react/direction-provider";
import { Select } from "@base-ui/react/select";
import { Check, ChevronDown, type LucideIcon } from "lucide-react";

type DropdownProps<Value extends string | number> = {
  label: string;
  value: Value;
  options: readonly { value: Value; label: string }[];
  onChange: (value: Value) => void;
  icon?: LucideIcon;
  hideLabel?: boolean;
  required?: boolean;
  disabled?: boolean;
  dir?: "rtl" | "ltr";
  className?: string;
};

export function Dropdown<Value extends string | number>({
  label,
  value,
  options,
  onChange,
  icon: Icon,
  hideLabel,
  required,
  disabled,
  dir = "rtl",
  className = "",
}: DropdownProps<Value>) {
  const portal = useRef<HTMLElement | null>(null);
  return (
    <DirectionProvider direction={dir}>
      <Select.Root<Value>
        items={options}
        value={value}
        onValueChange={(next) => {
          if (next !== null) onChange(next);
        }}
        required={required}
        disabled={disabled}
        modal={false}
      >
        <div className={`dropdown-field ${className}`} dir={dir}>
          {!Icon && !hideLabel && <Select.Label>{label}</Select.Label>}
          <Select.Trigger
            className="dropdown-trigger"
            aria-label={label}
            ref={(trigger) => {
              // A native modal makes portals outside its dialog inert.
              if (trigger)
                portal.current = trigger.closest("dialog") ?? document.body;
            }}
          >
            {Icon && <Icon className="dropdown-icon" size={19} aria-hidden />}
            <span className="dropdown-text">
              {Icon && <span className="dropdown-caption">{label}</span>}
              <Select.Value className="dropdown-value" />
            </span>
            <Select.Icon className="dropdown-chevron">
              <ChevronDown size={16} aria-hidden />
            </Select.Icon>
          </Select.Trigger>
        </div>
        <Select.Portal container={portal}>
          <Select.Positioner
            className="dropdown-positioner"
            dir={dir}
            positionMethod="fixed"
            alignItemWithTrigger={false}
            align="start"
            sideOffset={6}
            collisionPadding={8}
          >
            <Select.Popup className="dropdown-popup">
              <Select.List className="dropdown-list" aria-label={label}>
                {options.map((option) => (
                  <Select.Item
                    key={option.value}
                    value={option.value}
                    className="dropdown-option"
                  >
                    <Select.ItemText>{option.label}</Select.ItemText>
                    <Select.ItemIndicator className="dropdown-check">
                      <Check size={16} strokeWidth={2.4} aria-hidden />
                    </Select.ItemIndicator>
                  </Select.Item>
                ))}
              </Select.List>
            </Select.Popup>
          </Select.Positioner>
        </Select.Portal>
      </Select.Root>
    </DirectionProvider>
  );
}
