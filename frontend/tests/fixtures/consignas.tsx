import {StrictMode} from 'react';
import {createRoot} from 'react-dom/client';
import ConsignasExecution from '../../src/pages/ConsignasExecution';
createRoot(document.getElementById('root')!).render(<StrictMode><ConsignasExecution initialCaseId={new URLSearchParams(location.search).get('id')||''}/></StrictMode>);
