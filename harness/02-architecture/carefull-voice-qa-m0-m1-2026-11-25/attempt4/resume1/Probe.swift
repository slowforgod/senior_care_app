import UIKit
import CoreML

struct ProbeItem: Codable {
    let key: String
    let ids: [Int]
    let mask: [Int]
}

@main
final class ProbeDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?

    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        window = UIWindow(frame: UIScreen.main.bounds)
        window?.rootViewController = UIViewController()
        window?.makeKeyAndVisible()
        DispatchQueue.global(qos: .userInitiated).async { self.run() }
        return true
    }

    func run() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        var report: [String: Any] = ["runtime": "iOS Simulator", "computeUnits": "cpuOnly",
                                    "os": ProcessInfo.processInfo.operatingSystemVersionString,
                                    "items": [[String: Any]]()]
        do {
            let config = MLModelConfiguration()
            config.computeUnits = .cpuOnly
            let modelURL = Bundle.main.url(forResource: "e5-saturated-graph", withExtension: "mlmodelc")!
            let begin = Date()
            let model = try MLModel(contentsOf: modelURL, configuration: config)
            report["loadSeconds"] = Date().timeIntervalSince(begin)
            let inputURL = Bundle.main.url(forResource: "probe-inputs", withExtension: "json")!
            let items = try JSONDecoder().decode([ProbeItem].self, from: Data(contentsOf: inputURL))
            var results = [[String: Any]]()
            for item in items {
                do {
                    let start = Date()
                    let shape = [NSNumber(value: 1), NSNumber(value: item.ids.count)]
                    let ids = try MLMultiArray(shape: shape, dataType: .int32)
                    let mask = try MLMultiArray(shape: shape, dataType: .int32)
                    let tokenTypes = try MLMultiArray(shape: shape, dataType: .int32)
                    for n in item.ids.indices {
                        ids[n] = NSNumber(value: item.ids[n])
                        mask[n] = NSNumber(value: item.mask[n])
                        tokenTypes[n] = 0
                    }
                    let input = try MLDictionaryFeatureProvider(dictionary: ["input_ids": ids, "attention_mask": mask, "token_type_ids": tokenTypes])
                    let prediction = try model.prediction(from: input)
                    guard let hidden = prediction.featureValue(for: "last_hidden_state")?.multiArrayValue,
                          hidden.shape.map({ $0.intValue }) == [1, item.ids.count, 384], hidden.dataType == .float32 else {
                        throw NSError(domain: "Probe", code: 1, userInfo: [NSLocalizedDescriptionKey: "Unexpected hidden state shape/type"])
                    }
                    let ptr = hidden.dataPointer.bindMemory(to: Float.self, capacity: hidden.count)
                    let strides = hidden.strides.map { $0.intValue }
                    var vector = [Float](repeating: 0, count: 384)
                    let count = Float(item.mask.reduce(0, +))
                    for t in item.ids.indices where item.mask[t] != 0 {
                        for d in 0..<384 { vector[d] += ptr[t * strides[1] + d * strides[2]] }
                    }
                    for d in 0..<384 { vector[d] /= count }
                    let norm = sqrt(vector.reduce(Float(0)) { $0 + $1 * $1 })
                    for d in 0..<384 { vector[d] /= norm }
                    guard vector.allSatisfy({ $0.isFinite }) else { throw NSError(domain: "Probe", code: 2) }
                    results.append(["key": item.key, "tokens": item.ids.count, "vector": vector.map(Double.init),
                                    "seconds": Date().timeIntervalSince(start), "status": "INFERRED"])
                } catch {
                    results.append(["key": item.key, "status": "ERROR", "error": String(describing: error)])
                }
                report["items"] = results
                try JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]).write(to: docs.appendingPathComponent("probe-results.json"), options: .atomic)
            }
            report["status"] = "COMPLETED"
        } catch {
            report["status"] = "ERROR"
            report["error"] = String(describing: error)
        }
        try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]).write(to: docs.appendingPathComponent("probe-results.json"), options: .atomic)
        try? Data("done".utf8).write(to: docs.appendingPathComponent("probe-complete"), options: .atomic)
    }
}
