export {};

declare global {
  interface Window {
    aurora?: {
      toast: (
        message: string,
        options?: { variant?: string; title?: string; timeout?: number; icon?: boolean },
      ) => HTMLElement;
    };
  }
}
