const fs = require('fs');
const path = 'src/main/java/com/eucaliptus/client/ai/AiRemoteClient.java';
let text = fs.readFileSync(path, 'utf8');
const startMarker = '        String schema = AiModuleTuner.dumpSchemaJson();';
const endMarker = '        String jsonPayload;';
const start = text.indexOf(startMarker);
const end = text.indexOf(endMarker, start);
if (start < 0 || end < 0) { console.error('markers not found'); process.exit(1); }
const replacement = '        String systemInstruction = CraftCubeProfile.systemInstruction(AiModuleTuner.dumpSchemaJson());\n\n';
text = text.slice(0, start) + replacement + text.slice(end);
fs.writeFileSync(path, text, 'utf8');
console.log('replaced ' + (end - start) + ' chars');
