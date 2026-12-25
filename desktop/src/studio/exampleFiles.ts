// Loaded when somebody opens an example. Together these are larger than the rest of the Studio's data.
import aurelia from '../../../controller/src/examples/aurelia.json' with { type: 'json' };
import baths from '../../../controller/src/examples/baths.json' with { type: 'json' };
import cottage from '../../../controller/src/examples/cottage.json' with { type: 'json' };
import keep from '../../../controller/src/examples/keep.json' with { type: 'json' };
import lighthouse from '../../../controller/src/examples/lighthouse.json' with { type: 'json' };
import lodge from '../../../controller/src/examples/lodge.json' with { type: 'json' };
import teahouse from '../../../controller/src/examples/teahouse.json' with { type: 'json' };
import villa from '../../../controller/src/examples/villa.json' with { type: 'json' };

export const exampleFiles = { aurelia, baths, cottage, keep, lighthouse, lodge, teahouse, villa } as const;
