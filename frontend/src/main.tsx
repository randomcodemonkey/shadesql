import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import '@randomcodemonkey/aurora/aurora.css';
import '@randomcodemonkey/aurora/fontawesome.css';
import '@randomcodemonkey/aurora';
import { App } from './App';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <BrowserRouter>
      <App />
    </BrowserRouter>
  </StrictMode>,
);
