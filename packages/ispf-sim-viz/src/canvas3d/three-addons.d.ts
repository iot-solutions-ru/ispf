declare module "three/addons/loaders/GLTFLoader.js" {
  import type { Object3D } from "three";

  export class GLTFLoader {
    loadAsync(url: string): Promise<{ scene: Object3D }>;
  }
}
