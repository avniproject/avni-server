package org.avni.server.service.consent;

import org.avni.server.web.consent.SubjectTypeConsentController;
import org.avni.server.web.request.consent.SubjectTypeConsentRequest;
import org.junit.Test;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * The consent switch's save owns its transaction, so any caller of the service gets one, and the controller only
 * checks the privilege and turns a refusal into {message}.
 */
public class SubjectTypeConsentTransactionTest {
    @Test
    public void theServiceSaveIsTransactionalAndTheControllerIsNot() throws Exception {
        assertNotNull(SubjectTypeConsentService.class.getMethod("save", String.class, SubjectTypeConsentRequest.class).getAnnotation(Transactional.class));
        assertNull(SubjectTypeConsentController.class.getMethod("save", String.class, SubjectTypeConsentRequest.class).getAnnotation(Transactional.class));
    }
}
