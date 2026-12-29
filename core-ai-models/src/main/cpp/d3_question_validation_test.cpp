#include "d3_question_validation.h"
#include <stdexcept>
#include <string>

static common_json question() {
    return common_json::parse(R"({"hearth_edit":{"type":"choice","instructions":"Choose","criteria":{"keep_current":"Keep","a":"Apply"}}})");
}

static void must_reject(const common_json &q) {
    try { d3_validate_question(q); }
    catch (const std::exception &) { return; }
    throw std::runtime_error("Invalid question was accepted");
}

int main() {
    auto valid = question();
    d3_validate_question(valid);
    auto invalid = question();
    invalid["hearth_edit"]["unexpected"] = true;
    must_reject(invalid);
    invalid = question();
    invalid["hearth_edit"]["criteria"]["a"] = common_json::parse(R"({"image":"private"})");
    must_reject(invalid);
    invalid = question();
    invalid["hearth_edit"]["criteria"] = common_json::parse(R"({"a":"Apply","b":"Other"})");
    must_reject(invalid);
    invalid = question();
    invalid["hearth_edit"]["criteria"] = common_json::parse(R"({"keep_current":"Keep","../bad":"Apply"})");
    must_reject(invalid);
    invalid = question();
    invalid["hearth_edit"]["criteria"]["a"] = std::string(385, 'x');
    must_reject(invalid);
    std::string chinese;
    for (int i = 0; i < 4096; ++i) chinese += "\xe4\xb8\xad";
    valid["hearth_edit"]["instructions"] = chinese;
    d3_validate_question(valid); // 4096 UTF-16 units; more than 4096 UTF-8 bytes.
    valid["hearth_edit"]["instructions"] = chinese + "x";
    must_reject(valid);
    std::string emoji;
    for (int i = 0; i < 2048; ++i) emoji += "\xf0\x9f\x98\x80";
    valid["hearth_edit"]["instructions"] = emoji;
    d3_validate_question(valid); // Supplementary code points consume two UTF-16 units.
    valid["hearth_edit"]["instructions"] = emoji + "x";
    must_reject(valid);
    return 0;
}
