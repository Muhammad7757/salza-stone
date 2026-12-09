import { useEffect, useMemo, useRef, useState } from "react";
import { ChevronDown, Plus, Search, X } from "lucide-react";

export interface SearchableDropdownOption {
  readonly value: string;
  readonly label: string;
  readonly secondary?: string;
}

interface SearchableSelectProps {
  readonly label?: string;
  readonly placeholder?: string;
  readonly options: readonly SearchableDropdownOption[];
  readonly value: string;
  readonly onChange: (nextValue: string) => void;
  readonly allowCustom?: boolean;
  readonly customLabel?: string;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly emptyMessage?: string;
  readonly testId?: string;
}

export function SearchableSelect({
  label,
  placeholder = "Search or select...",
  options,
  value,
  onChange,
  allowCustom = true,
  customLabel = "Use custom entry",
  required = false,
  disabled = false,
  emptyMessage = "No matching records found.",
  testId,
}: SearchableSelectProps) {
  const [isOpen, setIsOpen] = useState(false);
  const [query, setQuery] = useState("");
  const containerRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const handleClickOutside = (event: MouseEvent) => {
      if (containerRef.current && !containerRef.current.contains(event.target as Node)) {
        setIsOpen(false);
      }
    };
    document.addEventListener("mousedown", handleClickOutside);
    return () => document.removeEventListener("mousedown", handleClickOutside);
  }, []);

  const selectedOption = useMemo(
    () => options.find((opt) => opt.value === value) ?? null,
    [options, value]
  );

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return options;
    return options.filter((opt) => {
      const hay = `${opt.label} ${opt.value} ${opt.secondary ?? ""}`.toLowerCase();
      return hay.includes(q);
    });
  }, [options, query]);

  const exactMatch = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return true;
    return options.some(
      (opt) => opt.value.toLowerCase() === q || opt.label.toLowerCase() === q
    );
  }, [options, query]);

  const displayText = selectedOption
    ? selectedOption.secondary
      ? `${selectedOption.label} · ${selectedOption.secondary}`
      : selectedOption.label
    : value;

  return (
    <div ref={containerRef} style={{ position: "relative", width: "100%" }} data-testid={testId}>
      {label && (
        <label style={{ fontSize: "12px", display: "block", marginBottom: "4px", fontWeight: 600 }}>
          {label}
          {required ? " *" : ""}
        </label>
      )}
      <button
        type="button"
        className="erp-input"
        disabled={disabled}
        onClick={() => {
          if (!disabled) {
            setIsOpen((prev) => !prev);
            setQuery("");
          }
        }}
        style={{
          width: "100%",
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          gap: "8px",
          textAlign: "left",
          cursor: disabled ? "not-allowed" : "pointer",
          minHeight: "38px",
          padding: "8px 10px",
        }}
        aria-expanded={isOpen}
      >
        <span
          style={{
            overflow: "hidden",
            textOverflow: "ellipsis",
            whiteSpace: "nowrap",
            color: displayText ? "var(--text-primary)" : "var(--text-muted)",
          }}
        >
          {displayText || placeholder}
        </span>
        <span style={{ display: "inline-flex", alignItems: "center", gap: "4px", flexShrink: 0 }}>
          {value && !required && !disabled && (
            <span
              role="button"
              tabIndex={0}
              aria-label="Clear selection"
              onClick={(e) => {
                e.stopPropagation();
                onChange("");
              }}
              onKeyDown={(e) => {
                if (e.key === "Enter" || e.key === " ") {
                  e.stopPropagation();
                  onChange("");
                }
              }}
              style={{ color: "var(--text-muted)", display: "inline-flex", padding: "2px" }}
            >
              <X size={13} />
            </span>
          )}
          <ChevronDown size={15} style={{ color: "var(--text-secondary)" }} />
        </span>
      </button>

      {isOpen && (
        <div
          style={{
            position: "absolute",
            top: "calc(100% + 4px)",
            left: 0,
            right: 0,
            zIndex: 1200,
            backgroundColor: "var(--bg-card)",
            border: "1px solid var(--border-subtle, #333)",
            borderRadius: "10px",
            boxShadow: "0 14px 36px rgba(0, 0, 0, 0.45)",
            overflow: "hidden",
          }}
        >
          <div
            style={{
              display: "flex",
              alignItems: "center",
              gap: "8px",
              padding: "8px 10px",
              borderBottom: "1px solid var(--border-subtle, #2d2d2d)",
              backgroundColor: "var(--bg-elevated)",
            }}
          >
            <Search size={14} style={{ color: "var(--text-muted)", flexShrink: 0 }} />
            <input
              type="text"
              autoFocus
              className="erp-input"
              placeholder={placeholder}
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              style={{
                width: "100%",
                border: "none",
                padding: "4px 2px",
                background: "transparent",
                outline: "none",
              }}
            />
          </div>

          <div style={{ maxHeight: "230px", overflowY: "auto" }}>
            {filtered.length === 0 ? (
              <div
                style={{
                  padding: "12px 14px",
                  fontSize: "12px",
                  color: "var(--text-muted)",
                }}
              >
                {emptyMessage}
              </div>
            ) : (
              filtered.map((opt) => {
                const isSelected = opt.value === value;
                return (
                  <button
                    key={opt.value}
                    type="button"
                    onClick={() => {
                      onChange(opt.value);
                      setIsOpen(false);
                      setQuery("");
                    }}
                    style={{
                      width: "100%",
                      textAlign: "left",
                      padding: "9px 12px",
                      border: "none",
                      borderBottom: "1px solid rgba(255,255,255,0.04)",
                      backgroundColor: isSelected ? "var(--gold-subtle)" : "transparent",
                      color: isSelected ? "var(--gold-primary)" : "var(--text-primary)",
                      cursor: "pointer",
                      display: "flex",
                      justifyContent: "space-between",
                      alignItems: "center",
                      gap: "10px",
                      fontSize: "12.5px",
                    }}
                  >
                    <span style={{ fontWeight: isSelected ? 700 : 500 }}>{opt.label}</span>
                    {opt.secondary && (
                      <span
                        className="mono"
                        style={{ fontSize: "11px", color: "var(--text-secondary)", flexShrink: 0 }}
                      >
                        {opt.secondary}
                      </span>
                    )}
                  </button>
                );
              })
            )}

            {allowCustom && query.trim().length > 0 && !exactMatch && (
              <button
                type="button"
                onClick={() => {
                  onChange(query.trim());
                  setIsOpen(false);
                  setQuery("");
                }}
                style={{
                  width: "100%",
                  textAlign: "left",
                  padding: "10px 12px",
                  border: "none",
                  borderTop: "1px solid var(--border-subtle, #2d2d2d)",
                  backgroundColor: "var(--bg-elevated)",
                  color: "var(--gold-primary)",
                  cursor: "pointer",
                  display: "flex",
                  alignItems: "center",
                  gap: "6px",
                  fontSize: "12.5px",
                  fontWeight: 600,
                }}
              >
                <Plus size={14} />
                {customLabel}: &ldquo;{query.trim()}&rdquo;
              </button>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
