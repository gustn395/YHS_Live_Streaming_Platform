import { Link } from 'react-router';
import { PasswordResetRequestForm } from '../../features/password/PasswordResetRequestForm';
import { PASSWORD_TEXT } from '../../features/password/passwordText';
import { apiClient } from '../apiClient';
import styles from './AuthLayout.module.css';

/** 비밀번호 재설정 요청 화면 `/password-reset/request`(공개, FE-D063 (1)). */
export function PasswordResetRequestPage() {
  return (
    <main className={styles.page}>
      <p className={styles.brand}>YHS Live Streaming</p>
      <div className={styles.card}>
        <h1 className={styles.title}>{PASSWORD_TEXT.requestTitle}</h1>
        <PasswordResetRequestForm client={apiClient} />
        <p className={styles.footer}>
          <Link to="/login">{PASSWORD_TEXT.toLogin}</Link>
        </p>
      </div>
    </main>
  );
}
