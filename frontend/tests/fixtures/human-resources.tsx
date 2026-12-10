import {StrictMode} from 'react';
import {createRoot} from 'react-dom/client';
import '../../src/styles.css';
import RecursoHumano from '../../src/pages/RecursoHumano';
createRoot(document.getElementById('root')!).render(<StrictMode><RecursoHumano/></StrictMode>);
