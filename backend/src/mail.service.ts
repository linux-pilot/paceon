import { Injectable, Logger } from '@nestjs/common';
import nodemailer, { Transporter } from 'nodemailer';
import { config } from './config.js';

export interface Mail {
  to: string;
  subject: string;
  text: string;
}

@Injectable()
export class MailService {
  private readonly log = new Logger(MailService.name);
  private readonly from: string;
  private readonly transport: Transporter | null;

  constructor() {
    const { smtp, mailFrom } = config();
    this.from = mailFrom;
    this.transport = smtp.host
      ? nodemailer.createTransport({
          host: smtp.host,
          port: smtp.port,
          secure: smtp.secure,
          requireTLS: !smtp.secure && !!smtp.user,
          auth: smtp.user ? { user: smtp.user, pass: smtp.password } : undefined,
        })
      : null;
  }

  /** Never throws: callers answer the same whether or not the mail went out (no account enumeration). */
  async send(mail: Mail): Promise<void> {
    if (!this.transport) {
      this.log.log(`SMTP_HOST not set, not sending. To: ${mail.to}\nSubject: ${mail.subject}\n${mail.text}`);
      return;
    }
    try {
      await this.transport.sendMail({ from: this.from, ...mail });
    } catch (e) {
      this.log.error(`Sending mail to ${mail.to} failed: ${(e as Error).message}`);
    }
  }
}
