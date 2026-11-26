import json,time
from pathlib import Path
import numpy as np
import onnxruntime as ort
O=Path(__file__).resolve().parent;R=O.parents[4]
g=json.loads((R/'build/app-assets/rag-golden.json').read_text());core={i['key']:i for i in json.loads((O/'simulator-results.partial.json').read_text())['items'] if 'vector' in i};rows=[]
for name,disabled in [('no_layernorm',['LayerNormFusionL1','LayerNormFusionL2']),('no_gelu',['GeluFusion']),('no_matmulscale',['MatMulScaleFusion']),('no_dynamic',['DynamicQuantizeMatMulFusion']),('no_integerfloat',['MatMulIntegerToFloatFusion'])]:
 level=ort.GraphOptimizationLevel.ORT_ENABLE_ALL
 op=ort.SessionOptions();op.intra_op_num_threads=2;op.inter_op_num_threads=1;op.graph_optimization_level=level
 s=ort.InferenceSession(str(R/'build/app-assets/rag/model_int8_pc.onnx'),op,providers=['CPUExecutionProvider'],disabled_optimizers=disabled)
 for item in g['items'][:12]:
  key=item['set']+'/'+item['id'];ids=np.array([item['token_ids']],dtype=np.int64);h=s.run(None,{'input_ids':ids,'attention_mask':np.ones_like(ids),'token_type_ids':np.zeros_like(ids)})[0];v=h.mean(1)[0];v/=np.linalg.norm(v)
  def cos(a):
   a=np.array(a,dtype=np.float32);return float(v@a/(np.linalg.norm(v)*np.linalg.norm(a)))
  rows.append({'key':key,'level':name,'golden_cosine':cos(item['query_vector']),'coreml_cosine':cos(core[key]['vector'])})
report={'kind':'bounded optimization differential probe; not product verification','cases':len(rows),'rows':rows};(O/'ort-fusion-diagnostic.json').write_text(json.dumps(report,indent=2));print(json.dumps(rows,indent=2))
