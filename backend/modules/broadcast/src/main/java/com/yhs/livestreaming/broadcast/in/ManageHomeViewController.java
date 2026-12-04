package com.yhs.livestreaming.broadcast.in;

import com.yhs.livestreaming.global.security.manage.ManagePaths;
import com.yhs.livestreaming.global.security.manage.ManageResult;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 관리 화면(JSP) 첫 화면 {@code GET /manage}(BC-D037). 인증은 보안 체인이 맡는다(G-D021). PRG 결과 코드는 허용 목록에
 * 있을 때만 화면에 넘기고 모르는 값은 무시한다(BC-D035).
 */
@Controller
class ManageHomeViewController {

    @GetMapping(ManagePaths.HOME)
    String home(@RequestParam(name = "result", required = false) String result, Model model) {
        ManageResult.fromCode(result).ifPresent(found -> model.addAttribute("result", found));
        return "manage/home";
    }
}
