import * as THREE from "three";

export type EntityPose3 = { id: string | number; x: number; y: number; z?: number };

/**
 * Beta WebGL viewer (three.js). Simple spheres for entities — not a 30fps SLA claim in CI.
 * When WebGL is unavailable (jsdom / headless), falls back to tracking entities without a scene.
 */
export class SimViewer3D {
  private entities: EntityPose3[] = [];
  private disposed = false;
  private container: HTMLElement | null = null;
  private renderer: THREE.WebGLRenderer | null = null;
  private scene: THREE.Scene | null = null;
  private camera: THREE.PerspectiveCamera | null = null;
  private meshes = new Map<string, THREE.Mesh>();
  private raf = 0;
  private mode: "beta" | "beta-no-webgl" = "beta-no-webgl";

  create(container: HTMLElement): void {
    if (this.disposed) {
      throw new Error("viewer disposed");
    }
    this.container = container;
    const width = Math.max(1, container.clientWidth || 320);
    const height = Math.max(1, container.clientHeight || 240);
    try {
      const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
      renderer.setSize(width, height);
      renderer.setPixelRatio(typeof window !== "undefined" ? Math.min(window.devicePixelRatio || 1, 2) : 1);
      container.replaceChildren(renderer.domElement);
      const scene = new THREE.Scene();
      scene.background = new THREE.Color(0x0f172a);
      const camera = new THREE.PerspectiveCamera(50, width / height, 0.1, 5000);
      camera.position.set(80, 80, 120);
      camera.lookAt(0, 0, 0);
      const light = new THREE.DirectionalLight(0xffffff, 1.1);
      light.position.set(40, 80, 20);
      scene.add(light);
      scene.add(new THREE.AmbientLight(0x6688aa, 0.55));
      const grid = new THREE.GridHelper(200, 20, 0x334155, 0x1e293b);
      scene.add(grid);
      this.renderer = renderer;
      this.scene = scene;
      this.camera = camera;
      this.mode = "beta";
      container.dataset.ispfSimViewer3d = "beta";
      const tick = () => {
        if (this.disposed || !this.renderer || !this.scene || !this.camera) {
          return;
        }
        this.renderer.render(this.scene, this.camera);
        this.raf = requestAnimationFrame(tick);
      };
      this.raf = requestAnimationFrame(tick);
    } catch {
      this.mode = "beta-no-webgl";
      container.dataset.ispfSimViewer3d = "beta-no-webgl";
      container.textContent = "3D beta (WebGL unavailable in this environment)";
    }
  }

  setEntities(entities: EntityPose3[]): void {
    this.entities = [...entities];
    if (!this.scene || this.mode !== "beta") {
      return;
    }
    const seen = new Set<string>();
    for (const e of entities) {
      const key = String(e.id);
      seen.add(key);
      let mesh = this.meshes.get(key);
      if (!mesh) {
        const geo = new THREE.SphereGeometry(3, 12, 12);
        const mat = new THREE.MeshStandardMaterial({ color: 0x38bdf8 });
        mesh = new THREE.Mesh(geo, mat);
        this.meshes.set(key, mesh);
        this.scene.add(mesh);
      }
      mesh.position.set(e.x, e.z ?? 3, e.y);
    }
    for (const [key, mesh] of this.meshes) {
      if (!seen.has(key)) {
        this.scene.remove(mesh);
        mesh.geometry.dispose();
        (mesh.material as THREE.Material).dispose();
        this.meshes.delete(key);
      }
    }
  }

  getEntities(): readonly EntityPose3[] {
    return this.entities;
  }

  getMode(): "beta" | "beta-no-webgl" {
    return this.mode;
  }

  dispose(): void {
    this.disposed = true;
    if (this.raf) {
      cancelAnimationFrame(this.raf);
      this.raf = 0;
    }
    for (const mesh of this.meshes.values()) {
      mesh.geometry.dispose();
      (mesh.material as THREE.Material).dispose();
      this.scene?.remove(mesh);
    }
    this.meshes.clear();
    this.renderer?.dispose();
    this.renderer = null;
    this.scene = null;
    this.camera = null;
    if (this.container) {
      this.container.replaceChildren();
      delete this.container.dataset.ispfSimViewer3d;
    }
    this.container = null;
    this.entities = [];
  }
}
