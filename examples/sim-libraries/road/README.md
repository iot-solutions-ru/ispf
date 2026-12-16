# Road / gate template

Truck **`Source` → gate `Service` → `SelectOutput` (weigh vs express) → `MoveTo` segments → `Sink`.**

Weigh traffic uses `gate→weigh→plant`. Express traffic uses the dedicated `g2pExpress` segment (`gate→plant`) — not a Delay that pretends to leave from the weigh node.

Illustrates road-site blocks without embedding customer weighbridge integrations in Java.
