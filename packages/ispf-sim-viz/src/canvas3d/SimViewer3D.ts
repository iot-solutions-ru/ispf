export type EntityPose3 = { id: string | number; x: number; y: number; z: number };

/**
 * Beta placeholder for a future WebGL viewer. No GPU dependency in E2 foundation.
 */
export class SimViewer3D {
  private entities: EntityPose3[] = [];
  private disposed = false;

  create(container: HTMLElement): void {
    if (this.disposed) {
      throw new Error("viewer disposed");
    }
    container.dataset.ispfSimViewer3d = "beta-stub";
  }

  setEntities(entities: EntityPose3[]): void {
    this.entities = [...entities];
  }

  getEntities(): readonly EntityPose3[] {
    return this.entities;
  }

  dispose(): void {
    this.disposed = true;
    this.entities = [];
  }
}
