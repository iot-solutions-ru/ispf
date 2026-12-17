import type { ReactNode } from "react";
import { useId } from "react";

interface Props {
  title: string;
  description: string;
  className: string;
  actions?: ReactNode;
  children: ReactNode;
}

export default function AdminSection({ title, description, className, actions, children }: Props) {
  const titleId = useId();
  return (
    <section className={`system-panel admin-section ${className}`} aria-labelledby={titleId}>
      <header className="admin-section-heading">
        <div>
          <h2 id={titleId}>{title}</h2>
          <p>{description}</p>
        </div>
        {actions}
      </header>
      {children}
    </section>
  );
}
