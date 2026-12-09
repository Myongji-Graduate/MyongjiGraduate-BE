package com.plzgraduate.myongjigraduatebe.user.application.service.withdraw;

import com.plzgraduate.myongjigraduatebe.auth.application.port.DeleteRefreshTokenPort;
import com.plzgraduate.myongjigraduatebe.completedcredit.application.port.DeleteCompletedCreditPort;
import com.plzgraduate.myongjigraduatebe.core.exception.ErrorCode;
import com.plzgraduate.myongjigraduatebe.core.meta.UseCase;
import com.plzgraduate.myongjigraduatebe.parsing.application.port.DeleteParsingTextHistoryPort;
import com.plzgraduate.myongjigraduatebe.takenlecture.application.port.TakenLectureRevisionPort;
import com.plzgraduate.myongjigraduatebe.takenlecture.application.usecase.delete.DeleteTakenLectureUseCase;
import com.plzgraduate.myongjigraduatebe.timetable.application.port.DeleteUserTimetablePort;
import com.plzgraduate.myongjigraduatebe.user.application.port.DeleteUserPort;
import com.plzgraduate.myongjigraduatebe.user.application.usecase.find.FindUserUseCase;
import com.plzgraduate.myongjigraduatebe.user.application.usecase.withdraw.WithDrawUserUseCase;
import com.plzgraduate.myongjigraduatebe.user.domain.model.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

@UseCase
@Transactional
@RequiredArgsConstructor
class WithDrawUserService implements WithDrawUserUseCase {

	private final TakenLectureRevisionPort takenLectureRevisionPort;
	private final FindUserUseCase findUserUseCase;
	private final DeleteTakenLectureUseCase deleteTakenLectureByUserUseCase;
	private final DeleteParsingTextHistoryPort deleteParsingTextHistoryPort;
	private final DeleteUserTimetablePort deleteUserTimetablePort;
	private final DeleteUserPort deleteUserPort;
	private final DeleteCompletedCreditPort deleteCompletedCreditPort;
	private final DeleteRefreshTokenPort deleteRefreshTokenPort;
	private final PasswordEncoder passwordEncoder;

	@Override
	public void withDraw(Long userId, String password) {
		// 수강 내역을 스냅샷 조회 후 PK로 지우므로, 첫 조회 전에 회원 행을 잠가 동시 등록 결과까지 보이게 한다.
		takenLectureRevisionPort.lockForChange(userId);
		User user = findUserUseCase.findUserById(userId);
		if (!user.matchPassword(passwordEncoder, password)) {
			throw new IllegalArgumentException(ErrorCode.INCORRECT_PASSWORD.toString());
		}
		deleteTakenLectureByUserUseCase.deleteAllTakenLecturesByUser(user);
		deleteParsingTextHistoryPort.deleteUserParsingTextHistory(user);
		deleteCompletedCreditPort.deleteAllCompletedCredits(user);
		deleteUserTimetablePort.deleteAllByUser(user);
		deleteRefreshTokenPort.deleteAllByUserId(userId);
		deleteUserPort.deleteUser(user);
	}
}
